package com.possaas.modules.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.util.Map;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ChangePasswordIntegrationTest {
    private static final String SCHEMA = "it_pwd_" + UUID.randomUUID().toString().replace("-", "");
    private static final String OLD_PASSWORD = "OldPassword123!";
    private static final String NEW_PASSWORD = "NewStrongPassword456!";

    @DynamicPropertySource
    static void isolatedSchema(DynamicPropertyRegistry registry) {
        String base = System.getenv().getOrDefault("DB_URL", "jdbc:postgresql://localhost:5432/kiot_tay_db");
        String url = base.contains("currentSchema=")
            ? base.replaceAll("currentSchema=[^&]*", "currentSchema=" + SCHEMA)
            : base + (base.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA;
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.flyway.schemas", () -> SCHEMA);
        registry.add("spring.datasource.hikari.schema", () -> SCHEMA);
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
        registry.add("spring.jpa.properties.hibernate.default_schema", () -> SCHEMA);
    }

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired PasswordEncoder passwordEncoder;

    @AfterAll
    void dropSchema() {
        assertThat(SCHEMA).matches("it_pwd_[0-9a-f]{32}");
        jdbcTemplate.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    @Test
    void ownerAndStaffChangePasswordRevokesSessionsClearsWebCookieAndAuditsSafely() throws Exception {
        TenantFixture owner = registerOwner();

        // Owner logs in on a web client (cookie mode) while keeping an earlier mobile refresh token
        MvcResult webLogin = mockMvc.perform(post("/api/v1/auth/login")
                .header("X-Auth-Transport", "cookie")
                .contentType(MediaType.APPLICATION_JSON)
                .content(loginJson(owner.email(), OLD_PASSWORD)))
            .andExpect(status().isOk())
            .andReturn();
        String webAccessToken = objectMapper.readTree(webLogin.getResponse().getContentAsString()).path("accessToken").asText();
        Cookie refreshCookie = webLogin.getResponse().getCookie("xaypos_rt");
        assertThat(refreshCookie).isNotNull();

        // Change password in cookie mode -> 204, no-store, cookie cleared
        MvcResult changed = mockMvc.perform(post("/api/v1/auth/me/change-password")
                .header("Authorization", "Bearer " + webAccessToken)
                .header("X-Auth-Transport", "cookie")
                .cookie(refreshCookie)
                .contentType(MediaType.APPLICATION_JSON)
                .content(changeBody(OLD_PASSWORD, NEW_PASSWORD, NEW_PASSWORD)))
            .andExpect(status().isNoContent())
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, Matchers.containsString("no-store")))
            .andReturn();
        assertThat(changed.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
            .anyMatch(header -> header.contains("Max-Age=0"));

        // Old mobile refresh token is revoked
        mockMvc.perform(post("/api/v1/auth/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"" + owner.refreshToken() + "\"}"))
            .andExpect(status().isUnauthorized());

        // Old password fails; new password succeeds
        mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(loginJson(owner.email(), OLD_PASSWORD)))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        String freshOwnerToken = loginAccessToken(owner.email(), NEW_PASSWORD);

        // Audit log contains USER_PASSWORD_CHANGED with revokedSessions and zero secrets
        Map<String, Object> auditRow = jdbcTemplate.queryForMap(
            "SELECT before_data::text AS before_txt, after_data::text AS after_txt FROM audit_logs "
                + "WHERE restaurant_id = ? AND action_code = 'USER_PASSWORD_CHANGED' AND entity_id = ?",
            owner.restaurantId(), owner.ownerId()
        );
        assertThat(auditRow.get("before_txt")).isNull();
        assertThat((String) auditRow.get("after_txt"))
            .contains("\"revokedSessions\"")
            .doesNotContain(OLD_PASSWORD, NEW_PASSWORD);

        // Staff (WAITER) can also change their own password without any special permission
        StaffFixture waiter = createStaff(owner.restaurantId(), freshOwnerToken);
        mockMvc.perform(post("/api/v1/auth/me/change-password")
                .header("Authorization", "Bearer " + waiter.accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(changeBody(OLD_PASSWORD, NEW_PASSWORD, NEW_PASSWORD)))
            .andExpect(status().isNoContent());

        mockMvc.perform(post("/api/v1/auth/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"" + waiter.refreshToken() + "\"}"))
            .andExpect(status().isUnauthorized());
        loginAccessToken(waiter.email(), NEW_PASSWORD);
    }

    @Test
    void superAdminWithNullRestaurantCanChangePassword() throws Exception {
        UUID superAdminRoleId = jdbcTemplate.queryForObject(
            "SELECT id FROM roles WHERE code = 'SUPER_ADMIN' AND restaurant_id IS NULL", UUID.class);
        UUID adminId = UUID.randomUUID();
        String adminEmail = "superadmin-pwd-" + shortId() + "@example.com";
        jdbcTemplate.update(
            "INSERT INTO users (id, restaurant_id, role_id, name, email, password_hash, is_active) VALUES (?, NULL, ?, 'Admin', ?, ?, true)",
            adminId, superAdminRoleId, adminEmail, passwordEncoder.encode(OLD_PASSWORD)
        );

        String adminToken = loginAccessToken(adminEmail, OLD_PASSWORD);
        mockMvc.perform(post("/api/v1/auth/me/change-password")
                .header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(changeBody(OLD_PASSWORD, NEW_PASSWORD, NEW_PASSWORD)))
            .andExpect(status().isNoContent());

        mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(loginJson(adminEmail, OLD_PASSWORD)))
            .andExpect(status().isUnauthorized());
        loginAccessToken(adminEmail, NEW_PASSWORD);
    }

    @Test
    void rejectsWrongCurrentPasswordValidationErrorsAndUnauthenticatedCalls() throws Exception {
        // Unauthenticated
        mockMvc.perform(post("/api/v1/auth/me/change-password")
                .contentType(MediaType.APPLICATION_JSON)
                .content(changeBody(OLD_PASSWORD, NEW_PASSWORD, NEW_PASSWORD)))
            .andExpect(status().isUnauthorized());

        TenantFixture owner = registerOwner();

        // Wrong current password leaves credentials and refresh token intact
        mockMvc.perform(post("/api/v1/auth/me/change-password")
                .header("Authorization", "Bearer " + owner.accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(changeBody("WrongPassword1!", NEW_PASSWORD, NEW_PASSWORD)))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));

        mockMvc.perform(post("/api/v1/auth/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"" + owner.refreshToken() + "\"}"))
            .andExpect(status().isOk());

        // Short new password -> 400 VALIDATION_ERROR
        mockMvc.perform(post("/api/v1/auth/me/change-password")
                .header("Authorization", "Bearer " + owner.accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(changeBody(OLD_PASSWORD, "short", "short")))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        // Mismatched confirmation -> 400 PASSWORD_CONFIRMATION_MISMATCH
        mockMvc.perform(post("/api/v1/auth/me/change-password")
                .header("Authorization", "Bearer " + owner.accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(changeBody(OLD_PASSWORD, NEW_PASSWORD, "DifferentPass789!")))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("PASSWORD_CONFIRMATION_MISMATCH"));

        // Unchanged password -> 400 PASSWORD_UNCHANGED
        mockMvc.perform(post("/api/v1/auth/me/change-password")
                .header("Authorization", "Bearer " + owner.accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(changeBody(OLD_PASSWORD, OLD_PASSWORD, OLD_PASSWORD)))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("PASSWORD_UNCHANGED"));

        // Unknown property -> 400 INVALID_REQUEST_BODY
        mockMvc.perform(post("/api/v1/auth/me/change-password")
                .header("Authorization", "Bearer " + owner.accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + OLD_PASSWORD + "\",\"newPassword\":\"" + NEW_PASSWORD
                    + "\",\"confirmNewPassword\":\"" + NEW_PASSWORD + "\",\"extra\":\"nope\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_REQUEST_BODY"));
    }

    private TenantFixture registerOwner() throws Exception {
        String suffix = shortId().toUpperCase();
        String code = "PW" + suffix;
        String email = "owner-" + suffix.toLowerCase() + "@example.com";
        String body = """
            {"restaurantCode":"%s","restaurantName":"Password Test Restaurant","timezone":"Asia/Ho_Chi_Minh","currencyCode":"VND","ownerName":"Owner","ownerEmail":"%s","password":"%s"}
            """.formatted(code, email, OLD_PASSWORD);
        String json = mockMvc.perform(post("/api/v1/auth/register-restaurant")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();
        JsonNode root = objectMapper.readTree(json);
        return new TenantFixture(
            UUID.fromString(root.path("user").path("restaurantId").asText()),
            UUID.fromString(root.path("user").path("id").asText()),
            email,
            root.path("accessToken").asText(),
            root.path("refreshToken").asText()
        );
    }

    private StaffFixture createStaff(UUID restaurantId, String ownerToken) throws Exception {
        UUID packageId = jdbcTemplate.queryForObject(
            "SELECT id FROM packages WHERE is_active = true ORDER BY price_amount DESC LIMIT 1", UUID.class);
        jdbcTemplate.update(
            """
            INSERT INTO restaurant_subscriptions
                (id, restaurant_id, package_id, status, start_at, end_at, auto_renew, price_amount, currency_code, feature_snapshot, activated_at)
            VALUES (?, ?, ?, 'ACTIVE', now() - interval '1 day', now() + interval '30 days', true, 199000, 'VND',
                    '{"schemaVersion":2,"maxStaff":5,"features":[{"code":"STAFF_MANAGEMENT","limits":{}}]}'::jsonb, now())
            """,
            UUID.randomUUID(), restaurantId, packageId
        );
        String staffEmail = "waiter-" + shortId() + "@example.com";
        String createBody = """
            {"name":"Waiter","email":"%s","phone":"0901112233","roleCode":"WAITER","initialPassword":"%s"}
            """.formatted(staffEmail, OLD_PASSWORD);
        mockMvc.perform(post("/api/v1/staff")
                .header("Authorization", "Bearer " + ownerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(createBody))
            .andExpect(status().isCreated());

        String logged = mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(loginJson(staffEmail, OLD_PASSWORD)))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        JsonNode node = objectMapper.readTree(logged);
        return new StaffFixture(staffEmail, node.path("accessToken").asText(), node.path("refreshToken").asText());
    }

    private String loginAccessToken(String email, String password) throws Exception {
        String json = mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(loginJson(email, password)))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(json).path("accessToken").asText();
    }

    private static String loginJson(String email, String password) {
        return "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
    }

    private static String changeBody(String current, String next, String confirm) {
        return "{\"currentPassword\":\"" + current + "\",\"newPassword\":\"" + next + "\",\"confirmNewPassword\":\"" + confirm + "\"}";
    }

    private static String shortId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 10).toLowerCase();
    }

    private record TenantFixture(UUID restaurantId, UUID ownerId, String email, String accessToken, String refreshToken) {}
    private record StaffFixture(String email, String accessToken, String refreshToken) {}
}
