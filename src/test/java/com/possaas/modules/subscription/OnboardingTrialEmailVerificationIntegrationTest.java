package com.possaas.modules.subscription;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.possaas.modules.auth.application.port.RegistrationMailer;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {
    "app.onboarding-subscription.enabled=true",
    "app.onboarding-subscription.package-code=TRIAL",
    "app.onboarding-subscription.duration-days=35",
    "app.auth.email-verification.enabled=true",
    "app.auth.email-verification.resend-cooldown=0s"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OnboardingTrialEmailVerificationIntegrationTest {
    private static final String SCHEMA = "it_onbe_" + UUID.randomUUID().toString().replace("-", "");
    private static final long MAIL_WAIT_MS = 5_000;

    @DynamicPropertySource
    static void isolated(DynamicPropertyRegistry p) {
        String base = System.getenv().getOrDefault("DB_URL", "jdbc:postgresql://localhost:5432/kiot_tay_db");
        String url = base.contains("currentSchema=")
            ? base.replaceAll("currentSchema=[^&]*", "currentSchema=" + SCHEMA)
            : base + (base.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA;
        p.add("spring.datasource.url", () -> url);
        p.add("spring.flyway.schemas", () -> SCHEMA);
        p.add("spring.datasource.hikari.schema", () -> SCHEMA);
        p.add("spring.flyway.default-schema", () -> SCHEMA);
        p.add("spring.jpa.properties.hibernate.default_schema", () -> SCHEMA);
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @MockitoBean RegistrationMailer mailer;

    @AfterAll
    void dropSchema() {
        assertThat(SCHEMA).matches("it_onbe_[0-9a-f]{32}");
        db.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    @Test
    void emailVerifiedRegistrationActivates35DayTrialWithMaxSixStaff() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        String code = "OTP" + suffix;
        String email = "otp-trial-" + suffix.toLowerCase() + "@example.com";

        String pendingJson = mvc.perform(post("/api/v1/auth/register-restaurant")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"restaurantCode":"%s","restaurantName":"OTP Trial Restaurant","timezone":"Asia/Ho_Chi_Minh","currencyCode":"VND","ownerName":"OTP Owner","ownerEmail":"%s","password":"StrongPassword123!"}
                    """.formatted(code, email)))
            .andExpect(status().isAccepted())
            .andReturn().getResponse().getContentAsString();
        UUID registrationId = UUID.fromString(json.readTree(pendingJson).path("registrationId").asText());

        ArgumentCaptor<String> codeCaptor = ArgumentCaptor.forClass(String.class);
        verify(mailer, timeout(MAIL_WAIT_MS)).sendVerificationCode(eq(email), eq("OTP Owner"), codeCaptor.capture(), any());

        String verifiedJson = mvc.perform(post("/api/v1/auth/registrations/" + registrationId + "/verify")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + codeCaptor.getValue() + "\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.accessToken").isNotEmpty())
            .andReturn().getResponse().getContentAsString();
        JsonNode verified = json.readTree(verifiedJson);
        String accessToken = verified.path("accessToken").asText();

        mvc.perform(get("/api/v1/subscriptions/current").header("Authorization", "Bearer " + accessToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.packageCode").value("TRIAL"))
            .andExpect(jsonPath("$.status").value("ACTIVE"))
            .andExpect(jsonPath("$.daysRemaining").value(35))
            .andExpect(jsonPath("$.maxStaff").value(6));

        mvc.perform(get("/api/v1/subscriptions/onboarding").header("Authorization", "Bearer " + accessToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.subscriptionState").value("ACTIVE"))
            .andExpect(jsonPath("$.canPurchase").value(false))
            .andExpect(jsonPath("$.allowedActions[0]").value("OPEN_APP"));
    }
}
