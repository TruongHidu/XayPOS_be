package com.possaas.modules.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.possaas.modules.auth.service.deletion.AccountDeletionPurgeService;
import com.possaas.modules.auth.service.deletion.UserAnonymizer;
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
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StaffDeletionIntegrationTest {
    private static final String SCHEMA = "it_sdel_" + UUID.randomUUID().toString().replace("-", "");
    private static final String OWNER_PASSWORD = "StrongPassword123!";
    private static final String STAFF_PASSWORD = "StaffPassword123!";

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
    @Autowired AccountDeletionPurgeService purgeService;

    @AfterAll
    void dropSchema() {
        assertThat(SCHEMA).matches("it_sdel_[0-9a-f]{32}");
        jdbcTemplate.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    @Test
    void ownerDeletesStaffImmediatelyAnonymizesPiiFreesCapacityAndEmailAndKeepsOrders() throws Exception {
        TenantFixture tenant = registerTenant(1); // maxStaff = 1 to verify immediate capacity release
        StaffFixture waiter = createStaff(tenant, "WAITER");

        // Capacity is now full (1/1)
        mockMvc.perform(post("/api/v1/staff")
                .header("Authorization", "Bearer " + tenant.ownerToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(createStaffBody("Second Staff", "second-" + shortId() + "@example.com", "WAITER")))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("STAFF_LIMIT_REACHED"));

        // Grant override permission & create historical order referencing waiter
        UUID menuViewId = jdbcTemplate.queryForObject("SELECT id FROM permissions WHERE code = 'MENU_VIEW'", UUID.class);
        jdbcTemplate.update(
            "INSERT INTO user_permissions (user_id, permission_id, effect, created_by) VALUES (?, ?, 'GRANT', ?)",
            waiter.id(), menuViewId, tenant.ownerId()
        );
        UUID orderId = UUID.randomUUID();
        jdbcTemplate.update(
            """
            INSERT INTO orders (id, restaurant_id, order_code, service_type, source_channel, status, payment_status,
                                currency_code, subtotal_amount, discount_amount, tax_amount, service_charge_amount,
                                total_amount, paid_amount, created_by, completed_at, created_at, updated_at,
                                idempotency_key, request_hash)
            VALUES (?, ?, ?, 'TAKEAWAY', 'WAITER', 'COMPLETED', 'PAID', 'VND', 45000, 0, 0, 0, 45000, 45000, ?,
                    now(), now(), now(), ?, ?)
            """,
            orderId, tenant.restaurantId(), "ORD-" + orderId.toString().substring(0, 8), waiter.id(),
            "idem-" + orderId, "0".repeat(64)
        );

        // Delete staff with reason
        mockMvc.perform(delete("/api/v1/staff/" + waiter.id())
                .queryParam("reason", "  Employee resigned  ")
                .header("Authorization", "Bearer " + tenant.ownerToken()))
            .andExpect(status().isNoContent())
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, Matchers.containsString("no-store")));

        // Existing JWT rejected immediately, refresh token removed, login fails
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + waiter.accessToken()))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("ACCOUNT_INACTIVE"));
        mockMvc.perform(post("/api/v1/auth/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"" + waiter.refreshToken() + "\"}"))
            .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + waiter.email() + "\",\"password\":\"" + STAFF_PASSWORD + "\"}"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));

        // DB verification: PII scrubbed, overrides/tokens deleted, historical order intact
        Map<String, Object> userRow = jdbcTemplate.queryForMap(
            "SELECT name, email, phone, is_active, deleted_at FROM users WHERE id = ?", waiter.id());
        assertThat(userRow.get("name")).isEqualTo(UserAnonymizer.DELETED_DISPLAY_NAME);
        assertThat(userRow.get("email")).isEqualTo(UserAnonymizer.anonymizedEmail(waiter.id()));
        assertThat(userRow.get("phone")).isNull();
        assertThat(userRow.get("is_active")).isEqualTo(false);
        assertThat(userRow.get("deleted_at")).isNotNull();

        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM user_permissions WHERE user_id = ?", Long.class, waiter.id())).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM auth_refresh_tokens WHERE user_id = ?", Long.class, waiter.id())).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM orders WHERE id = ? AND created_by = ?", Long.class, orderId, waiter.id())).isEqualTo(1L);

        // Hidden from staff list & detail, second delete returns 404
        mockMvc.perform(get("/api/v1/staff").header("Authorization", "Bearer " + tenant.ownerToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.content", Matchers.hasSize(1)))
            .andExpect(jsonPath("$.content[0].id").value(tenant.ownerId().toString()));
        mockMvc.perform(get("/api/v1/staff/" + waiter.id()).header("Authorization", "Bearer " + tenant.ownerToken()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("USER_NOT_FOUND"));
        mockMvc.perform(delete("/api/v1/staff/" + waiter.id()).header("Authorization", "Bearer " + tenant.ownerToken()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("USER_NOT_FOUND"));

        // Audit log has STAFF_DELETED with reason and zero PII
        Map<String, Object> auditRow = jdbcTemplate.queryForMap(
            "SELECT before_data::text AS before_txt, after_data::text AS after_txt FROM audit_logs "
                + "WHERE restaurant_id = ? AND action_code = 'STAFF_DELETED' AND entity_id = ?",
            tenant.restaurantId(), waiter.id()
        );
        assertThat((String) auditRow.get("before_txt")).doesNotContain(waiter.email(), "0901112233", "Test Staff");
        assertThat((String) auditRow.get("after_txt")).contains("\"deleted\": true").contains("Employee resigned");

        // Both maxStaff capacity and original email are immediately reusable
        mockMvc.perform(post("/api/v1/staff")
                .header("Authorization", "Bearer " + tenant.ownerToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(createStaffBody("Rehired Staff", waiter.email(), "WAITER")))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.email").value(waiter.email()));
    }

    @Test
    void deletingStaffWithPendingSelfDeletionMarksSelfDeletionCompleted() throws Exception {
        TenantFixture tenant = registerTenant(5);
        StaffFixture waiter = createStaff(tenant, "WAITER");

        // Staff submits self-deletion request (PENDING)
        mockMvc.perform(post("/api/v1/auth/me/deletion-request")
                .header("Authorization", "Bearer " + waiter.accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + STAFF_PASSWORD + "\"}"))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.status").value("PENDING"));

        // Owner immediately deletes the staff member
        mockMvc.perform(delete("/api/v1/staff/" + waiter.id())
                .header("Authorization", "Bearer " + tenant.ownerToken()))
            .andExpect(status().isNoContent());

        Map<String, Object> deletionRow = jdbcTemplate.queryForMap(
            "SELECT status, completed_at FROM account_deletion_requests WHERE user_id = ?", waiter.id());
        assertThat(deletionRow.get("status")).isEqualTo("COMPLETED");
        assertThat(deletionRow.get("completed_at")).isNotNull();

        // Cancel fails with 401 and purge job has nothing left to process
        mockMvc.perform(post("/api/v1/auth/account-deletion/cancel")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + waiter.email() + "\",\"password\":\"" + STAFF_PASSWORD + "\"}"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        assertThat(purgeService.purgeDueBatch(50)).isZero();
    }

    @Test
    void enforcesRoleMatrixPermissionCatalogCrossTenantIsolationAndReasonValidation() throws Exception {
        TenantFixture tenantA = registerTenant(10);
        TenantFixture tenantB = registerTenant(10);

        StaffFixture manager1 = createStaff(tenantA, "MANAGER");
        StaffFixture manager2 = createStaff(tenantA, "MANAGER");
        StaffFixture waiterA = createStaff(tenantA, "WAITER");
        StaffFixture waiterB = createStaff(tenantB, "WAITER");

        // Permission catalog shows STAFF_DELETE for OWNER
        String catalog = mockMvc.perform(get("/api/v1/staff/permissions")
                .header("Authorization", "Bearer " + tenantA.ownerToken()))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        assertThat(catalog).contains("STAFF_DELETE");

        // MANAGER does not have STAFF_DELETE by default
        mockMvc.perform(delete("/api/v1/staff/" + waiterA.id())
                .header("Authorization", "Bearer " + manager1.accessToken()))
            .andExpect(status().isForbidden());

        // OWNER grants STAFF_DELETE to manager1; manager1 logs in to receive updated JWT claims
        mockMvc.perform(put("/api/v1/staff/" + manager1.id() + "/permissions")
                .header("Authorization", "Bearer " + tenantA.ownerToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"grants\":[\"STAFF_DELETE\"],\"denies\":[]}"))
            .andExpect(status().isOk());
        String manager1FreshToken = loginToken(manager1.email(), STAFF_PASSWORD);

        // manager1 can delete WAITER
        mockMvc.perform(delete("/api/v1/staff/" + waiterA.id())
                .header("Authorization", "Bearer " + manager1FreshToken))
            .andExpect(status().isNoContent());

        // manager1 cannot delete another MANAGER, OWNER, or self
        mockMvc.perform(delete("/api/v1/staff/" + manager2.id())
                .header("Authorization", "Bearer " + manager1FreshToken))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("STAFF_TARGET_FORBIDDEN"));
        mockMvc.perform(delete("/api/v1/staff/" + tenantA.ownerId())
                .header("Authorization", "Bearer " + manager1FreshToken))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("OWNER_ACCOUNT_PROTECTED"));
        mockMvc.perform(delete("/api/v1/staff/" + manager1.id())
                .header("Authorization", "Bearer " + manager1FreshToken))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("STAFF_SELF_MANAGEMENT_NOT_ALLOWED"));

        // OWNER cannot self-delete via staff endpoint
        mockMvc.perform(delete("/api/v1/staff/" + tenantA.ownerId())
                .header("Authorization", "Bearer " + tenantA.ownerToken()))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("OWNER_ACCOUNT_PROTECTED"));

        // Cross-tenant isolation returns 404 USER_NOT_FOUND
        mockMvc.perform(delete("/api/v1/staff/" + waiterB.id())
                .header("Authorization", "Bearer " + tenantA.ownerToken()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("USER_NOT_FOUND"));

        // Overlong reason rejected with 400 VALIDATION_ERROR
        mockMvc.perform(delete("/api/v1/staff/" + manager2.id())
                .queryParam("reason", "a".repeat(501))
                .header("Authorization", "Bearer " + tenantA.ownerToken()))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    private TenantFixture registerTenant(int maxStaff) throws Exception {
        String suffix = shortId().toUpperCase();
        String code = "SD" + suffix;
        String email = "owner-" + suffix.toLowerCase() + "@example.com";
        String body = """
            {"restaurantCode":"%s","restaurantName":"Staff Del Restaurant","timezone":"Asia/Ho_Chi_Minh","currencyCode":"VND","ownerName":"Owner","ownerEmail":"%s","password":"%s"}
            """.formatted(code, email, OWNER_PASSWORD);
        String json = mockMvc.perform(post("/api/v1/auth/register-restaurant")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();
        JsonNode root = objectMapper.readTree(json);
        UUID restaurantId = UUID.fromString(root.path("user").path("restaurantId").asText());
        UUID ownerId = UUID.fromString(root.path("user").path("id").asText());

        UUID packageId = jdbcTemplate.queryForObject(
            "SELECT id FROM packages WHERE is_active = true ORDER BY price_amount DESC LIMIT 1", UUID.class);
        String snapshot = """
            {"schemaVersion":2,"maxStaff":%d,"features":[{"code":"STAFF_MANAGEMENT","limits":{}},{"code":"STAFF_PERMISSION","limits":{}}]}
            """.formatted(maxStaff);
        jdbcTemplate.update(
            """
            INSERT INTO restaurant_subscriptions
                (id, restaurant_id, package_id, status, start_at, end_at, auto_renew, price_amount, currency_code, feature_snapshot, activated_at)
            VALUES (?, ?, ?, 'ACTIVE', now() - interval '1 day', now() + interval '30 days', true, 199000, 'VND', ?::jsonb, now())
            """,
            UUID.randomUUID(), restaurantId, packageId, snapshot
        );

        return new TenantFixture(restaurantId, ownerId, root.path("accessToken").asText());
    }

    private StaffFixture createStaff(TenantFixture tenant, String roleCode) throws Exception {
        String email = "staff-" + shortId() + "@example.com";
        String created = mockMvc.perform(post("/api/v1/staff")
                .header("Authorization", "Bearer " + tenant.ownerToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(createStaffBody("Test Staff", email, roleCode)))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(objectMapper.readTree(created).path("id").asText());

        String logged = mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + STAFF_PASSWORD + "\"}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        JsonNode node = objectMapper.readTree(logged);
        return new StaffFixture(id, email, node.path("accessToken").asText(), node.path("refreshToken").asText());
    }

    private String loginToken(String email, String password) throws Exception {
        String logged = mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(logged).path("accessToken").asText();
    }

    private static String createStaffBody(String name, String email, String roleCode) {
        return """
            {"name":"%s","email":"%s","phone":"0901112233","roleCode":"%s","initialPassword":"%s"}
            """.formatted(name, email, roleCode, STAFF_PASSWORD);
    }

    private static String shortId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 10).toLowerCase();
    }

    private record TenantFixture(UUID restaurantId, UUID ownerId, String ownerToken) {}
    private record StaffFixture(UUID id, String email, String accessToken, String refreshToken) {}
}
