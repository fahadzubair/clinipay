package demo.payinparts;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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

@SpringBootTest
@AutoConfigureMockMvc
class ClinicAccessTest {
    private static final Staff HILLSIDE = new Staff("hillside", "", 2, "Hillside Clinic");

    @Autowired MockMvc web;
    @Autowired JdbcClient db;
    @Autowired DemoData demoData;

    private long riversideBill;

    @BeforeEach
    void startClean() {
        demoData.reset();
        riversideBill = db.sql("SELECT MIN(id) FROM bill WHERE clinic_id = 1").query(Long.class).single();
    }

    @Test
    void onlyTheRightPasswordSignsIn() throws Exception {
        web.perform(formLogin().user("hillside").password("demo-only")).andExpect(authenticated().withUsername("hillside"));
        web.perform(formLogin().user("hillside").password("wrong")).andExpect(unauthenticated());
        web.perform(formLogin().user("nobody").password("demo-only")).andExpect(unauthenticated());
    }

    @Test
    void nothingIsVisibleWithoutSigningIn() throws Exception {
        web.perform(get("/api/state")).andExpect(status().isUnauthorized());
        web.perform(post("/api/reset").with(csrf())).andExpect(status().isUnauthorized());
    }

    @Test
    void anotherSiteCannotSendRequestsForStaff() throws Exception {
        web.perform(post("/api/collect").with(user(HILLSIDE))).andExpect(status().isForbidden());
    }

    @Test
    void aClinicSeesOnlyItsOwnBills() throws Exception {
        web.perform(get("/api/state").with(user(HILLSIDE)))
                .andExpect(jsonPath("$.bills", hasSize(1)))
                .andExpect(jsonPath("$.bills[0].description").value("Eye surgery"));
    }

    @Test
    void aClinicCannotTouchAnotherClinicsBill() throws Exception {
        web.perform(post("/api/bills/{id}/reveal", riversideBill).with(user(HILLSIDE)).with(csrf()))
                .andExpect(status().isBadRequest());
        web.perform(get("/api/preview?payments=3&billId=" + riversideBill).with(user(HILLSIDE)))
                .andExpect(status().isBadRequest());
        web.perform(post("/api/plans").with(user(HILLSIDE)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"billId\":" + riversideBill + ",\"payments\":3,\"cardToken\":\"tok_demo_visa\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void historyAndTotalsStayInsideTheClinic() throws Exception {
        Staff riverside = new Staff("riverside", "", 1, "Riverside Clinic");
        web.perform(post("/api/plans").with(user(riverside)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"billId\":" + riversideBill + ",\"payments\":3,\"cardToken\":\"tok_demo_visa\"}"));
        web.perform(post("/api/collect").with(user(riverside)).with(csrf()))
                .andExpect(jsonPath("$.totals.takenFromCardsCents").value(40_000))
                .andExpect(jsonPath("$.events[1].who").value("riverside"));
        web.perform(get("/api/state").with(user(HILLSIDE)))
                .andExpect(jsonPath("$.totals.takenFromCardsCents").value(0))
                .andExpect(jsonPath("$.events", hasSize(0)));
    }
}
