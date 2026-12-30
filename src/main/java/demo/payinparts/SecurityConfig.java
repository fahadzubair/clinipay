package demo.payinparts;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

@Configuration
public class SecurityConfig {
    private record StaffRow(String username, String passwordHash, long clinicId, String clinicName) {}

    @Bean
    SecurityFilterChain security(HttpSecurity http) throws Exception {
        CsrfTokenRequestAttributeHandler csrfHandler = new CsrfTokenRequestAttributeHandler();
        csrfHandler.setCsrfRequestAttributeName(null); // send the cookie on every page, so the screens can read it
        return http.authorizeHttpRequests(a -> a.requestMatchers("/login.html", "/login.js", "/style.css", "/favicon.svg", "/pay.html", "/pay.js", "/api/pay/**")
                        .permitAll()
                        .anyRequest()
                        .authenticated())
                .exceptionHandling(e -> e.defaultAuthenticationEntryPointFor(
                        new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),
                        PathPatternRequestMatcher.withDefaults().matcher("/api/**")))
                .formLogin(f -> f.loginPage("/login.html")
                        .loginProcessingUrl("/login")
                        .defaultSuccessUrl("/", true)
                        .failureUrl("/login.html?error")
                        .permitAll())
                .logout(l -> l.logoutSuccessUrl("/login.html"))
                .csrf(c -> c.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                        .csrfTokenRequestHandler(csrfHandler))
                .headers(h -> h.contentSecurityPolicy(
                        p -> p.policyDirectives("default-src 'self'; frame-ancestors 'none'; form-action 'self'")))
                .build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    UserDetailsService staffAccounts(JdbcClient db) {
        return username -> db.sql("""
                SELECT s.username, s.password_hash, s.clinic_id, c.name AS clinic_name
                FROM staff s JOIN clinic c ON c.id = s.clinic_id WHERE s.username = ?""")
                .param(username)
                .query(StaffRow.class)
                .optional()
                .map(r -> new Staff(r.username(), r.passwordHash(), r.clinicId(), r.clinicName()))
                .orElseThrow(() -> new UsernameNotFoundException("Unknown user"));
    }
}
