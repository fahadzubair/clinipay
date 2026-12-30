package demo.payinparts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
class PaymentLinksTest {
    @Autowired MockMvc web;
    @Autowired JdbcClient db;
    @Autowired PaymentLinks links;
    @Autowired DemoCalendar calendar;
    @Autowired DemoData demoData;

    private long bill;

    @BeforeEach
    void startClean() {
        demoData.reset();
        bill = db.sql("SELECT id FROM bill WHERE reference = 'RV-1001'").query(Long.class).single();
    }

    @Test
    void aPatientCanSetUpAPlanWithoutAnAccount() throws Exception {
        String token = links.create(1, "tester", bill);
        send("view", token).andExpect(status().isOk())
                .andExpect(jsonPath("$.clinic").value("Riverside Clinic"))
                .andExpect(jsonPath("$.payments", hasSize(0)))
                .andExpect(content().string(not(containsString("Maya"))));
        send("plan", token).andExpect(status().isOk()).andExpect(jsonPath("$.payments", hasSize(3)));
        send("plan", token).andExpect(status().isBadRequest());
        assertThat(db.sql("SELECT who FROM audit_event WHERE kind = 'PLAN'").query(String.class).single())
                .isEqualTo("patient");
    }

    @Test
    void wrongOldAndReplacedLinksDoNotWork() throws Exception {
        send("view", "guess").andExpect(status().isBadRequest());

        String first = links.create(1, "tester", bill);
        String second = links.create(1, "tester", bill);
        send("view", first).andExpect(status().isBadRequest());

        calendar.skipDays(PaymentLinks.VALID_DAYS);
        send("view", second).andExpect(status().isOk());
        calendar.skipDays(1);
        send("view", second).andExpect(status().isBadRequest());
        send("plan", second).andExpect(status().isBadRequest());
    }

    @Test
    void theDatabaseNeverHoldsAWorkingLink() {
        String token = links.create(1, "tester", bill);
        assertThat(db.sql("SELECT token_hash FROM payment_link").query(String.class).single()).isNotEqualTo(token);
        assertThat(db.sql("SELECT message FROM audit_event").query(String.class).list()).noneMatch(m -> m.contains(token));
    }

    @Test
    void aClinicCannotMakeALinkForAnotherClinicsBill() {
        assertThatThrownBy(() -> links.create(2, "tester", bill)).hasMessage("Bill not found");
    }

    private ResultActions send(String path, String token) throws Exception {
        return web.perform(post("/api/pay/" + path).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + token + "\",\"payments\":3,\"cardToken\":\"tok_demo_visa\"}"));
    }
}
