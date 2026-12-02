package com.possaas.modules.subscription;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {
    "app.onboarding-subscription.enabled=true",
    "app.onboarding-subscription.package-code=TRIAL",
    "app.onboarding-subscription.duration-days=35",
    "app.auth.email-verification.enabled=false",
    "subscription-purchase.accept-new=true"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OnboardingTrialIntegrationTest {
    private static final String SCHEMA = "it_onb_" + UUID.randomUUID().toString().replace("-", "");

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

    @AfterAll
    void dropSchema() {
        assertThat(SCHEMA).matches("it_onb_[0-9a-f]{32}");
        db.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    @Test
    void directRegistrationActivates35DayFullFeatureTrialAndBlocksEarlyUpgradeAndHidesTrialFromPublicCatalog()
        throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        String code = "TRL" + suffix;
        String email = "trial-" + suffix.toLowerCase() + "@example.com";

        String registerJson = mvc.perform(post("/api/v1/auth/register-restaurant")
                .contentType(MediaType.APPLICATION_JSON)
                .content(registerBody(code, email)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.accessToken").isNotEmpty())
            .andReturn().getResponse().getContentAsString();

        JsonNode registered = json.readTree(registerJson);
        String accessToken = registered.path("accessToken").asText();

        int activeFeatureCount = db.queryForObject("SELECT count(*) FROM features WHERE is_active = TRUE", Integer.class);

        mvc.perform(get("/api/v1/subscriptions/current").header("Authorization", "Bearer " + accessToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.packageCode").value("TRIAL"))
            .andExpect(jsonPath("$.status").value("ACTIVE"))
            .andExpect(jsonPath("$.daysRemaining").value(35))
            .andExpect(jsonPath("$.maxStaff").value(6))
            .andExpect(jsonPath("$.features.length()").value(activeFeatureCount))
            .andExpect(jsonPath("$.features[?(@.code == 'MENU_MANAGEMENT')]").exists())
            .andExpect(jsonPath("$.features[?(@.code == 'TABLE_MANAGEMENT')]").exists())
            .andExpect(jsonPath("$.features[?(@.code == 'INVENTORY_MANAGEMENT')]").exists())
            .andExpect(jsonPath("$.features[?(@.code == 'DETAIL_REPORT')]").exists());

        mvc.perform(get("/api/v1/subscriptions/onboarding").header("Authorization", "Bearer " + accessToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.subscriptionState").value("ACTIVE"))
            .andExpect(jsonPath("$.currentSubscription.effective").value(true))
            .andExpect(jsonPath("$.currentSubscription.packageCode").value("TRIAL"))
            .andExpect(jsonPath("$.canPurchase").value(false))
            .andExpect(jsonPath("$.blockedReason").value("SUBSCRIPTION_ALREADY_ACTIVE"))
            .andExpect(jsonPath("$.allowedActions[0]").value("OPEN_APP"));

        // Entitlement-protected operational endpoints work immediately with no paywall.
        mvc.perform(get("/api/v1/menu/groups").header("Authorization", "Bearer " + accessToken))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/tables").header("Authorization", "Bearer " + accessToken))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/inventory/warehouses").header("Authorization", "Bearer " + accessToken))
            .andExpect(status().isOk());

        // Early upgrade is blocked while trial is active.
        mvc.perform(post("/api/v1/subscription-purchases")
                .header("Authorization", "Bearer " + accessToken)
                .header("Idempotency-Key", "early-upgrade-" + suffix)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"packageCode\":\"PRO\"}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("SUBSCRIPTION_ALREADY_ACTIVE"));

        // Public pricing catalog excludes TRIAL and hides /packages/TRIAL.
        mvc.perform(get("/api/v1/packages"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[?(@.code == 'TRIAL')]").doesNotExist())
            .andExpect(jsonPath("$[?(@.code == 'BASIC')]").exists())
            .andExpect(jsonPath("$[?(@.code == 'PRO')]").exists())
            .andExpect(jsonPath("$[?(@.code == 'PREMIUM')]").exists());

        mvc.perform(get("/api/v1/packages/TRIAL"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("PACKAGE_NOT_FOUND"));
    }

    @Test
    void registrationRollsBackAtomicallyWhenTrialPackageIsUnavailable() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        String code = "RBK" + suffix;
        String email = "rollback-" + suffix.toLowerCase() + "@example.com";

        db.update("UPDATE packages SET is_active = FALSE WHERE code = 'TRIAL'");
        try {
            mvc.perform(post("/api/v1/auth/register-restaurant")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(registerBody(code, email)))
                .andExpect(status().is5xxServerError());

            assertThat(db.queryForObject("SELECT count(*) FROM restaurants WHERE code = ?", Integer.class, code))
                .isZero();
            assertThat(db.queryForObject("SELECT count(*) FROM users WHERE email = ?", Integer.class, email))
                .isZero();
        } finally {
            db.update("UPDATE packages SET is_active = TRUE WHERE code = 'TRIAL'");
        }
    }

    private static String registerBody(String code, String email) {
        return """
            {"restaurantCode":"%s","restaurantName":"Trial Restaurant","timezone":"Asia/Ho_Chi_Minh","currencyCode":"VND","ownerName":"Trial Owner","ownerEmail":"%s","password":"StrongPassword123!"}
            """.formatted(code, email);
    }
}
