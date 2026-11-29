package com.possaas.modules.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.possaas.modules.auth.application.port.RegistrationMailer;
import java.util.List;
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

/**
 * Sign-up confirmed by an e-mail code, end to end. The mailer is stubbed and hands the codes to the test; mails
 * are sent after commit on another thread, hence the {@code timeout} verifications.
 */
@SpringBootTest(properties = {
    "app.auth.email-verification.enabled=true",
    "app.auth.email-verification.resend-cooldown=0s"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class EmailVerificationIntegrationTest {
    private static final String SCHEMA = "it_evf_" + UUID.randomUUID().toString().replace("-", "");
    private static final String PASSWORD = "StrongPassword123!";
    private static final long MAIL_WAIT_MS = 5_000;

    @DynamicPropertySource static void isolated(DynamicPropertyRegistry p) {
        String base = System.getenv().getOrDefault("DB_URL", "jdbc:postgresql://localhost:5432/kiot_tay_db");
        String url = base.contains("currentSchema=") ? base.replaceAll("currentSchema=[^&]*", "currentSchema=" + SCHEMA)
            : base + (base.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA;
        p.add("spring.datasource.url", () -> url); p.add("spring.flyway.schemas", () -> SCHEMA);
        p.add("spring.datasource.hikari.schema", () -> SCHEMA);
        p.add("spring.flyway.default-schema", () -> SCHEMA); p.add("spring.jpa.properties.hibernate.default_schema", () -> SCHEMA);
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @MockitoBean RegistrationMailer mailer;

    @AfterAll void dropSchema() {
        assertThat(SCHEMA).matches("it_evf_[0-9a-f]{32}");
        db.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    @Test void nothingIsCreatedUntilTheEmailedCodeIsConfirmedThenTheOwnerIsLoggedIn() throws Exception {
        String email = uniqueEmail();
        UUID registration = start(email);
        assertThat(count("users", email)).isZero();

        String code = mailedCode(email, 1);
        mvc.perform(confirm(registration, code))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.accessToken").isNotEmpty())
            .andExpect(jsonPath("$.user.role").value("OWNER"))
            .andExpect(jsonPath("$.user.email").value(email));

        assertThat(count("users", email)).isOne();
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
            .andExpect(status().isOk());
        mvc.perform(confirm(registration, code))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("REGISTRATION_NOT_FOUND"));
    }

    @Test void wrongCodesLockTheCodeAndAResendIssuesAFreshOne() throws Exception {
        String email = uniqueEmail();
        UUID registration = start(email);
        String first = mailedCode(email, 1);
        String wrong = first.equals("000000") ? "111111" : "000000";

        for (int i = 0; i < 5; i++) {
            mvc.perform(confirm(registration, wrong)).andExpect(jsonPath("$.code").value("REGISTRATION_CODE_INVALID"));
        }
        mvc.perform(confirm(registration, first))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("REGISTRATION_CODE_LOCKED"));

        mvc.perform(post("/api/v1/auth/registrations/" + registration + "/resend"))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.registrationId").value(registration.toString()));
        String second = mailedCode(email, 2);

        mvc.perform(confirm(registration, second)).andExpect(status().isCreated());
        assertThat(count("users", email)).isOne();
    }

    @Test void anEmailWithAnAccountGetsTheSameAnswerButOnlyANotice() throws Exception {
        String email = uniqueEmail();
        UUID first = start(email);
        mvc.perform(confirm(first, mailedCode(email, 1))).andExpect(status().isCreated());

        JsonNode second = startBody(email);

        assertThat(fieldNames(second)).containsExactlyInAnyOrder("registrationId", "codeExpiresAt", "resendAvailableAt");
        verify(mailer, timeout(MAIL_WAIT_MS)).sendAlreadyRegistered(email);
        verify(mailer, timeout(MAIL_WAIT_MS).times(1)).sendVerificationCode(eq(email), any(), any(), any());
        mvc.perform(confirm(UUID.fromString(second.get("registrationId").asText()), "123456"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("REGISTRATION_CODE_INVALID"));
    }

    @Test void aCodeOnlyOpensTheSignUpItWasSentFor() throws Exception {
        String email = uniqueEmail();
        UUID mine = start(email);
        String mineCode = mailedCode(email, 1);
        // Someone else signs up with the same address: their code reaches the mailbox too, but stays bound to theirs.
        UUID theirs = start(email);
        String theirCode = mailedCode(email, 2);

        if (!mineCode.equals(theirCode)) {
            mvc.perform(confirm(theirs, mineCode)).andExpect(jsonPath("$.code").value("REGISTRATION_CODE_INVALID"));
        }
        mvc.perform(confirm(mine, mineCode)).andExpect(status().isCreated());

        mvc.perform(confirm(theirs, theirCode))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("EMAIL_EXISTS"));
    }

    @Test void unknownSignUpsAndMalformedCodesAreRejected() throws Exception {
        mvc.perform(confirm(UUID.randomUUID(), "123456"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("REGISTRATION_NOT_FOUND"));
        mvc.perform(post("/api/v1/auth/registrations/" + UUID.randomUUID() + "/resend"))
            .andExpect(status().isNotFound());
        mvc.perform(confirm(UUID.randomUUID(), "12ab56"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    private UUID start(String email) throws Exception {
        return UUID.fromString(startBody(email).get("registrationId").asText());
    }

    private JsonNode startBody(String email) throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();
        String body = """
            {"restaurantCode":"EV%s","restaurantName":"Verified Restaurant","timezone":"Asia/Ho_Chi_Minh","currencyCode":"VND","ownerName":"Verified Owner","ownerEmail":"%s","password":"%s"}
            """.formatted(suffix, email, PASSWORD);
        String response = mvc.perform(post("/api/v1/auth/register-restaurant")
                .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.accessToken").doesNotExist())
            .andReturn().getResponse().getContentAsString();
        return json.readTree(response);
    }

    /** The code of the {@code nth} verification mail sent to this address. */
    private String mailedCode(String email, int nth) {
        ArgumentCaptor<String> codes = ArgumentCaptor.forClass(String.class);
        verify(mailer, timeout(MAIL_WAIT_MS).times(nth)).sendVerificationCode(eq(email), any(), codes.capture(), any());
        return codes.getAllValues().get(nth - 1);
    }

    private org.springframework.test.web.servlet.RequestBuilder confirm(UUID registration, String code) {
        return post("/api/v1/auth/registrations/" + registration + "/verify")
            .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"" + code + "\"}");
    }

    private Integer count(String table, String email) {
        return db.queryForObject("SELECT count(*) FROM " + table + " WHERE email = ?", Integer.class, email);
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new java.util.ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static String uniqueEmail() {
        return "verify-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12) + "@example.com";
    }
}
