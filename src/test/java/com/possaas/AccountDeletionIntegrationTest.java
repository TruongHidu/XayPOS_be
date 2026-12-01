package com.possaas;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.possaas.modules.auth.service.deletion.AccountDeletionPurgeService;
import com.possaas.modules.auth.service.deletion.UserAnonymizer;
import jakarta.servlet.http.Cookie;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest(properties = {
    "app.rate-limit.enabled=false",
    "app.jobs.account-deletion-purge.enabled=false"
})
@AutoConfigureMockMvc
@Import(AccountDeletionIntegrationTest.MutableClockConfig.class)
class AccountDeletionIntegrationTest {
    private static final String OWNER_PASSWORD = "StrongPassword123!";
    private static final String STAFF_PASSWORD = "StaffPassword123!";

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired AccountDeletionPurgeService purgeService;
    @Autowired AdjustableClock testClock;

    private final List<UUID> createdRestaurantIds = new ArrayList<>();
    private final List<UUID> createdStandaloneUserIds = new ArrayList<>();

    @BeforeEach
    void resetClock() {
        testClock.resetToNow();
    }

    @AfterEach
    void cleanUp() {
        testClock.resetToNow();
        jdbcTemplate.execute("ALTER TABLE audit_logs DISABLE TRIGGER audit_logs_no_update");
        try {
            for (UUID restaurantId : createdRestaurantIds) {
                jdbcTemplate.update("DELETE FROM audit_logs WHERE restaurant_id = ?", restaurantId);
                jdbcTemplate.update("DELETE FROM account_deletion_requests WHERE restaurant_id = ?", restaurantId);
                jdbcTemplate.update("DELETE FROM order_item_status_history WHERE order_item_id IN (SELECT id FROM order_items WHERE restaurant_id = ?)", restaurantId);
                jdbcTemplate.update("DELETE FROM order_items WHERE restaurant_id = ?", restaurantId);
                jdbcTemplate.update("DELETE FROM orders WHERE restaurant_id = ?", restaurantId);
                jdbcTemplate.update("DELETE FROM items WHERE restaurant_id = ?", restaurantId);
                jdbcTemplate.update("DELETE FROM item_groups WHERE restaurant_id = ?", restaurantId);
                jdbcTemplate.update("DELETE FROM subscription_payment_attempts WHERE restaurant_id = ?", restaurantId);
                jdbcTemplate.update("DELETE FROM subscription_purchases WHERE restaurant_id = ?", restaurantId);
                jdbcTemplate.update("DELETE FROM restaurant_subscriptions WHERE restaurant_id = ?", restaurantId);
                jdbcTemplate.update("DELETE FROM auth_refresh_tokens WHERE user_id IN (SELECT id FROM users WHERE restaurant_id = ?)", restaurantId);
                jdbcTemplate.update("DELETE FROM user_permissions WHERE user_id IN (SELECT id FROM users WHERE restaurant_id = ?)", restaurantId);
                jdbcTemplate.update("DELETE FROM users WHERE restaurant_id = ?", restaurantId);
                jdbcTemplate.update("DELETE FROM restaurants WHERE id = ?", restaurantId);
            }
            for (UUID userId : createdStandaloneUserIds) {
                jdbcTemplate.update("DELETE FROM audit_logs WHERE actor_user_id = ? OR entity_id = ?", userId, userId);
                jdbcTemplate.update("DELETE FROM auth_refresh_tokens WHERE user_id = ?", userId);
                jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);
            }
        } finally {
            jdbcTemplate.execute("ALTER TABLE audit_logs ENABLE TRIGGER audit_logs_no_update");
            createdRestaurantIds.clear();
            createdStandaloneUserIds.clear();
        }
    }

    @Test
    void staffSelfDeletionGracePeriodCancelAndGuards() throws Exception {
        TenantFixture fixture = registerTenantWithSubscription();
        StaffFixture staff = createStaff(fixture, "WAITER");

        // Preview for staff is USER_ONLY
        mockMvc.perform(get("/api/v1/auth/me/deletion-preview")
                .header("Authorization", "Bearer " + staff.accessToken()))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, Matchers.containsString("no-store")))
            .andExpect(jsonPath("$.roleCode").value("WAITER"))
            .andExpect(jsonPath("$.scope").value("USER_ONLY"))
            .andExpect(jsonPath("$.gracePeriodDays").value(30))
            .andExpect(jsonPath("$.willDeleteRestaurant").value(false))
            .andExpect(jsonPath("$.requiresRestaurantConfirmation").value(false));

        // Wrong password rejected
        mockMvc.perform(post("/api/v1/auth/me/deletion-request")
                .header("Authorization", "Bearer " + staff.accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"WrongPass123!\"}"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));

        // Submit deletion request
        mockMvc.perform(post("/api/v1/auth/me/deletion-request")
                .header("Authorization", "Bearer " + staff.accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + STAFF_PASSWORD + "\",\"reason\":\"Leaving job\"}"))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.scope").value("USER_ONLY"))
            .andExpect(jsonPath("$.status").value("PENDING"))
            .andExpect(jsonPath("$.scheduledPurgeAt").isNotEmpty());

        // Existing access token immediately blocked
        mockMvc.perform(get("/api/v1/auth/me")
                .header("Authorization", "Bearer " + staff.accessToken()))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("ACCOUNT_INACTIVE"));

        // Refresh token revoked
        mockMvc.perform(post("/api/v1/auth/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"" + staff.refreshToken() + "\"}"))
            .andExpect(status().isUnauthorized());

        // Wrong password login still returns 401 (does not reveal pending deletion)
        mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + staff.email() + "\",\"password\":\"WrongPass123!\"}"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));

        // Valid password login returns 403 ACCOUNT_DELETION_PENDING with structured details
        mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + staff.email() + "\",\"password\":\"" + STAFF_PASSWORD + "\"}"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("ACCOUNT_DELETION_PENDING"))
            .andExpect(jsonPath("$.details.scope").value("USER_ONLY"))
            .andExpect(jsonPath("$.details.scheduledPurgeAt").isNotEmpty());

        // Owner cannot re-enable staff while self-deletion is PENDING
        mockMvc.perform(patch("/api/v1/staff/" + staff.userId() + "/status")
                .header("Authorization", "Bearer " + fixture.ownerAccessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"active\":true}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("ACCOUNT_DELETION_PENDING"));

        // Wrong password on cancel returns 401
        mockMvc.perform(post("/api/v1/auth/account-deletion/cancel")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + staff.email() + "\",\"password\":\"WrongPass123!\"}"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));

        // Cancel within 30 days restores staff account
        mockMvc.perform(post("/api/v1/auth/account-deletion/cancel")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + staff.email() + "\",\"password\":\"" + STAFF_PASSWORD + "\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("CANCELLED"))
            .andExpect(jsonPath("$.scope").value("USER_ONLY"));

        // Staff can log in again normally
        mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + staff.email() + "\",\"password\":\"" + STAFF_PASSWORD + "\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accessToken").isNotEmpty());
    }

    @Test
    void staffPurgeAfter30DaysAnonymizesPiiKeepsOrderFksAndReleasesEmail() throws Exception {
        TenantFixture fixture = registerTenantWithSubscription();
        StaffFixture staff = createStaff(fixture, "WAITER");

        // Attach a user_permission override and a historical order referencing staff.userId
        UUID menuViewPermissionId = jdbcTemplate.queryForObject(
            "SELECT id FROM permissions WHERE code = 'MENU_VIEW'", UUID.class);
        jdbcTemplate.update(
            "INSERT INTO user_permissions (user_id, permission_id, effect, created_by) VALUES (?, ?, 'GRANT', ?)",
            staff.userId(), menuViewPermissionId, fixture.ownerId()
        );
        UUID orderId = UUID.randomUUID();
        jdbcTemplate.update(
            """
            INSERT INTO orders (id, restaurant_id, order_code, service_type, source_channel, status, payment_status,
                                currency_code, subtotal_amount, discount_amount, tax_amount, service_charge_amount,
                                total_amount, paid_amount, created_by, completed_at, created_at, updated_at,
                                idempotency_key, request_hash)
            VALUES (?, ?, ?, 'TAKEAWAY', 'WAITER', 'COMPLETED', 'PAID', 'VND', 50000, 0, 0, 0, 50000, 50000, ?,
                    now(), now(), now(), ?, ?)
            """,
            orderId, fixture.restaurantId(), "ORD-" + orderId.toString().substring(0, 8), staff.userId(),
            "idem-" + orderId, "0".repeat(64)
        );

        mockMvc.perform(post("/api/v1/auth/me/deletion-request")
                .header("Authorization", "Bearer " + staff.accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + STAFF_PASSWORD + "\"}"))
            .andExpect(status().isAccepted());

        // Advance clock past 30-day grace period and run purge
        testClock.advance(Duration.ofDays(31));
        assertThat(purgeService.purgeDueBatch(50)).isEqualTo(1);
        assertThat(purgeService.purgeDueBatch(50)).isEqualTo(0);

        Map<String, Object> purgedUser = jdbcTemplate.queryForMap(
            "SELECT name, email, phone, is_active, deleted_at FROM users WHERE id = ?", staff.userId());
        assertThat(purgedUser.get("name")).isEqualTo(UserAnonymizer.DELETED_DISPLAY_NAME);
        assertThat(purgedUser.get("email")).isEqualTo(UserAnonymizer.anonymizedEmail(staff.userId()));
        assertThat(purgedUser.get("phone")).isNull();
        assertThat(purgedUser.get("is_active")).isEqualTo(false);
        assertThat(purgedUser.get("deleted_at")).isNotNull();

        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM user_permissions WHERE user_id = ?", Long.class, staff.userId())).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM auth_refresh_tokens WHERE user_id = ?", Long.class, staff.userId())).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM orders WHERE id = ? AND created_by = ?", Long.class, orderId, staff.userId())).isEqualTo(1L);

        // Audit logs must not contain original PII email
        Long piiAuditHits = jdbcTemplate.queryForObject(
            """
            SELECT count(*) FROM audit_logs
            WHERE restaurant_id = ?
              AND action_code IN ('ACCOUNT_DELETION_REQUESTED', 'ACCOUNT_DELETION_PURGED')
              AND (coalesce(before_data::text, '') LIKE ? OR coalesce(after_data::text, '') LIKE ?)
            """,
            Long.class, fixture.restaurantId(), "%" + staff.email() + "%", "%" + staff.email() + "%"
        );
        assertThat(piiAuditHits).isZero();

        // Reset clock to wall time and verify the released email can be used to create a new staff account
        testClock.resetToNow();
        String recreateBody = """
            {"name":"New Staff","email":"%s","phone":"0909000111","roleCode":"WAITER","initialPassword":"%s"}
            """.formatted(staff.email(), STAFF_PASSWORD);
        mockMvc.perform(post("/api/v1/staff")
                .header("Authorization", "Bearer " + fixture.ownerAccessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(recreateBody))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.email").value(staff.email()));
    }

    @Test
    void soleOwnerSelfDeletionWebCookieClearAndCancelPreservesAdminSuspension() throws Exception {
        TenantFixture fixture = registerTenantWithSubscription();
        StaffFixture staff = createStaff(fixture, "WAITER");
        String publicToken = jdbcTemplate.queryForObject(
            "SELECT public_order_token FROM restaurants WHERE id = ?", String.class, fixture.restaurantId());

        // Owner logs in with cookie transport (simulating Web Deletion Page)
        MvcResult webLogin = mockMvc.perform(post("/api/v1/auth/login")
                .header("X-Auth-Transport", "cookie")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + fixture.ownerEmail() + "\",\"password\":\"" + OWNER_PASSWORD + "\"}"))
            .andExpect(status().isOk())
            .andReturn();
        String webAccessToken = objectMapper.readTree(webLogin.getResponse().getContentAsString()).path("accessToken").asText();
        Cookie refreshCookie = webLogin.getResponse().getCookie("xaypos_rt");
        assertThat(refreshCookie).isNotNull();

        // Preview shows RESTAURANT_AND_ALL_USERS with active staff & active subscription
        mockMvc.perform(get("/api/v1/auth/me/deletion-preview")
                .header("Authorization", "Bearer " + webAccessToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.roleCode").value("OWNER"))
            .andExpect(jsonPath("$.scope").value("RESTAURANT_AND_ALL_USERS"))
            .andExpect(jsonPath("$.willDeleteRestaurant").value(true))
            .andExpect(jsonPath("$.requiresRestaurantConfirmation").value(true))
            .andExpect(jsonPath("$.activeStaffCount").value(1))
            .andExpect(jsonPath("$.hasActiveSubscription").value(true));

        // Missing confirmation returns 400
        mockMvc.perform(post("/api/v1/auth/me/deletion-request")
                .header("Authorization", "Bearer " + webAccessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + OWNER_PASSWORD + "\",\"confirmRestaurantDeletion\":false}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("RESTAURANT_DELETION_CONFIRMATION_REQUIRED"));

        // Confirmed deletion clears web cookie and suspends restaurant immediately
        MvcResult requested = mockMvc.perform(post("/api/v1/auth/me/deletion-request")
                .header("Authorization", "Bearer " + webAccessToken)
                .header("X-Auth-Transport", "cookie")
                .cookie(refreshCookie)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + OWNER_PASSWORD + "\",\"confirmRestaurantDeletion\":true}"))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.scope").value("RESTAURANT_AND_ALL_USERS"))
            .andExpect(jsonPath("$.status").value("PENDING"))
            .andReturn();
        assertThat(requested.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
            .anyMatch(header -> header.contains("Max-Age=0"));

        // Staff blocked and public QR menu returns 404
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + staff.accessToken()))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("RESTAURANT_INACTIVE"));
        mockMvc.perform(get("/api/v1/public/menu/restaurants/" + publicToken))
            .andExpect(status().isNotFound());

        // Owner login returns 403 ACCOUNT_DELETION_PENDING
        mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + fixture.ownerEmail() + "\",\"password\":\"" + OWNER_PASSWORD + "\"}"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("ACCOUNT_DELETION_PENDING"))
            .andExpect(jsonPath("$.details.scope").value("RESTAURANT_AND_ALL_USERS"));

        // Cancel within grace period restores ACTIVE restaurant and staff access
        mockMvc.perform(post("/api/v1/auth/account-deletion/cancel")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + fixture.ownerEmail() + "\",\"password\":\"" + OWNER_PASSWORD + "\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("CANCELLED"));

        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + staff.accessToken()))
            .andExpect(status().isOk());

        // Request deletion again, then simulate Admin setting SUSPENDED during grace period -> cancel must keep SUSPENDED
        String freshOwnerToken = loginAccessToken(fixture.ownerEmail(), OWNER_PASSWORD);
        mockMvc.perform(post("/api/v1/auth/me/deletion-request")
                .header("Authorization", "Bearer " + freshOwnerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + OWNER_PASSWORD + "\",\"confirmRestaurantDeletion\":true}"))
            .andExpect(status().isAccepted());

        jdbcTemplate.update("UPDATE restaurants SET status = 'SUSPENDED' WHERE id = ?", fixture.restaurantId());

        mockMvc.perform(post("/api/v1/auth/account-deletion/cancel")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + fixture.ownerEmail() + "\",\"password\":\"" + OWNER_PASSWORD + "\"}"))
            .andExpect(status().isOk());

        String restoredStatus = jdbcTemplate.queryForObject(
            "SELECT status FROM restaurants WHERE id = ?", String.class, fixture.restaurantId());
        assertThat(restoredStatus).isEqualTo("SUSPENDED");
    }

    @Test
    void soleOwnerPurgeAfter30DaysScrubsTenantCancelsSubscriptionClearsImagesAndReleasesCodeAndEmail() throws Exception {
        TenantFixture fixture = registerTenantWithSubscription();
        StaffFixture staff = createStaff(fixture, "CASHIER");

        // Configure transfer account & menu item with image URL
        jdbcTemplate.update(
            "UPDATE restaurants SET phone = '0901234567', address = '123 Le Loi', legal_name = 'Legal Co', "
                + "transfer_bank_bin = '970415', transfer_account_number = '123456789', transfer_account_name = 'NGUYEN VAN A' "
                + "WHERE id = ?",
            fixture.restaurantId()
        );
        UUID itemId = UUID.randomUUID();
        jdbcTemplate.update(
            """
            INSERT INTO items (id, restaurant_id, item_type, name, base_unit, sale_price, image_url, is_active, created_at, updated_at)
            VALUES (?, ?, 'MENU_ITEM', 'Pho Bo', 'bowl', 55000, 'https://res.cloudinary.com/demo/image/upload/v1/pho.jpg', true, now(), now())
            """,
            itemId, fixture.restaurantId()
        );

        mockMvc.perform(post("/api/v1/auth/me/deletion-request")
                .header("Authorization", "Bearer " + fixture.ownerAccessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + OWNER_PASSWORD + "\",\"confirmRestaurantDeletion\":true}"))
            .andExpect(status().isAccepted());

        // Advance clock past 30 days and run purge
        testClock.advance(Duration.ofDays(31));
        assertThat(purgeService.purgeDueBatch(50)).isEqualTo(1);

        Map<String, Object> restaurant = jdbcTemplate.queryForMap(
            """
            SELECT status, deleted_at, legal_name, phone, address, public_order_token,
                   transfer_bank_bin, transfer_account_number, transfer_account_name,
                   qr_table_ordering_enabled, qr_takeaway_ordering_enabled
            FROM restaurants WHERE id = ?
            """,
            fixture.restaurantId()
        );
        assertThat(restaurant.get("status")).isEqualTo("INACTIVE");
        assertThat(restaurant.get("deleted_at")).isNotNull();
        assertThat(restaurant.get("legal_name")).isNull();
        assertThat(restaurant.get("phone")).isNull();
        assertThat(restaurant.get("address")).isNull();
        assertThat(restaurant.get("public_order_token")).isNull();
        assertThat(restaurant.get("transfer_bank_bin")).isNull();
        assertThat(restaurant.get("transfer_account_number")).isNull();
        assertThat(restaurant.get("transfer_account_name")).isNull();
        assertThat(restaurant.get("qr_table_ordering_enabled")).isEqualTo(false);
        assertThat(restaurant.get("qr_takeaway_ordering_enabled")).isEqualTo(false);

        // Both owner and staff anonymized
        for (UUID uid : List.of(fixture.ownerId(), staff.userId())) {
            Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT name, email, deleted_at, is_active FROM users WHERE id = ?", uid);
            assertThat(row.get("name")).isEqualTo(UserAnonymizer.DELETED_DISPLAY_NAME);
            assertThat(row.get("email")).isEqualTo(UserAnonymizer.anonymizedEmail(uid));
            assertThat(row.get("deleted_at")).isNotNull();
            assertThat(row.get("is_active")).isEqualTo(false);
        }

        // Item image URL cleared
        String imageUrl = jdbcTemplate.queryForObject("SELECT image_url FROM items WHERE id = ?", String.class, itemId);
        assertThat(imageUrl).isNull();

        // Active subscription cancelled
        Map<String, Object> sub = jdbcTemplate.queryForMap(
            "SELECT status, auto_renew, cancelled_at FROM restaurant_subscriptions WHERE restaurant_id = ?",
            fixture.restaurantId()
        );
        assertThat(sub.get("status")).isEqualTo("CANCELLED");
        assertThat(sub.get("auto_renew")).isEqualTo(false);
        assertThat(sub.get("cancelled_at")).isNotNull();

        // Original restaurantCode and ownerEmail can register a new tenant cleanly
        testClock.resetToNow();
        String reregisterBody = """
            {"restaurantCode":"%s","restaurantName":"Reborn Restaurant","timezone":"Asia/Ho_Chi_Minh","currencyCode":"VND","ownerName":"Owner Again","ownerEmail":"%s","password":"%s"}
            """.formatted(fixture.restaurantCode(), fixture.ownerEmail(), OWNER_PASSWORD);
        String reregisterJson = mockMvc.perform(post("/api/v1/auth/register-restaurant")
                .contentType(MediaType.APPLICATION_JSON)
                .content(reregisterBody))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();
        UUID newRestaurantId = UUID.fromString(objectMapper.readTree(reregisterJson).path("user").path("restaurantId").asText());
        createdRestaurantIds.add(newRestaurantId);
        assertThat(newRestaurantId).isNotEqualTo(fixture.restaurantId());
    }

    @Test
    void superAdminIsRejectedFromPreviewAndDeletionRequest() throws Exception {
        UUID superAdminRoleId = jdbcTemplate.queryForObject(
            "SELECT id FROM roles WHERE code = 'SUPER_ADMIN' AND restaurant_id IS NULL", UUID.class);
        UUID adminId = UUID.randomUUID();
        String adminEmail = "superadmin-del-" + adminId.toString().substring(0, 8) + "@example.com";
        jdbcTemplate.update(
            "INSERT INTO users (id, restaurant_id, role_id, name, email, password_hash, is_active) VALUES (?, NULL, ?, 'Admin', ?, ?, true)",
            adminId, superAdminRoleId, adminEmail, passwordEncoder.encode(OWNER_PASSWORD)
        );
        createdStandaloneUserIds.add(adminId);

        String adminToken = loginAccessToken(adminEmail, OWNER_PASSWORD);

        mockMvc.perform(get("/api/v1/auth/me/deletion-preview")
                .header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("SUPER_ADMIN_DELETION_NOT_ALLOWED"));

        mockMvc.perform(post("/api/v1/auth/me/deletion-request")
                .header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + OWNER_PASSWORD + "\"}"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("SUPER_ADMIN_DELETION_NOT_ALLOWED"));
    }

    private TenantFixture registerTenantWithSubscription() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();
        String code = "DEL" + suffix;
        String email = "owner-" + suffix.toLowerCase() + "@example.com";
        String registerBody = """
            {"restaurantCode":"%s","restaurantName":"Deletion Test Restaurant","timezone":"Asia/Ho_Chi_Minh","currencyCode":"VND","ownerName":"Test Owner","ownerEmail":"%s","password":"%s"}
            """.formatted(code, email, OWNER_PASSWORD);
        String json = mockMvc.perform(post("/api/v1/auth/register-restaurant")
                .contentType(MediaType.APPLICATION_JSON)
                .content(registerBody))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();
        JsonNode root = objectMapper.readTree(json);
        UUID restaurantId = UUID.fromString(root.path("user").path("restaurantId").asText());
        UUID ownerId = UUID.fromString(root.path("user").path("id").asText());
        createdRestaurantIds.add(restaurantId);

        // Attach an active subscription with STAFF_MANAGEMENT so owner can create staff
        UUID packageId = jdbcTemplate.queryForObject(
            "SELECT id FROM packages WHERE is_active = true ORDER BY price_amount DESC LIMIT 1", UUID.class);
        jdbcTemplate.update(
            """
            INSERT INTO restaurant_subscriptions
                (id, restaurant_id, package_id, status, start_at, end_at, auto_renew, price_amount, currency_code, feature_snapshot, activated_at)
            VALUES (?, ?, ?, 'ACTIVE', now() - interval '1 day', now() + interval '30 days', true, 199000, 'VND',
                    '{"schemaVersion":2,"maxStaff":10,"features":[{"code":"STAFF_MANAGEMENT","limits":{}}]}'::jsonb, now())
            """,
            UUID.randomUUID(), restaurantId, packageId
        );

        return new TenantFixture(restaurantId, code, ownerId, email, root.path("accessToken").asText());
    }

    private StaffFixture createStaff(TenantFixture fixture, String roleCode) throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toLowerCase();
        String staffEmail = "staff-" + suffix + "@example.com";
        String createBody = """
            {"name":"Test Staff","email":"%s","phone":"0901112233","roleCode":"%s","initialPassword":"%s"}
            """.formatted(staffEmail, roleCode, STAFF_PASSWORD);
        String createdJson = mockMvc.perform(post("/api/v1/staff")
                .header("Authorization", "Bearer " + fixture.ownerAccessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(createBody))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();
        UUID staffId = UUID.fromString(objectMapper.readTree(createdJson).path("id").asText());

        String loginJson = mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + staffEmail + "\",\"password\":\"" + STAFF_PASSWORD + "\"}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        JsonNode logged = objectMapper.readTree(loginJson);
        return new StaffFixture(staffId, staffEmail, logged.path("accessToken").asText(), logged.path("refreshToken").asText());
    }

    private String loginAccessToken(String email, String password) throws Exception {
        String json = mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(json).path("accessToken").asText();
    }

    private record TenantFixture(UUID restaurantId, String restaurantCode, UUID ownerId, String ownerEmail, String ownerAccessToken) {}
    private record StaffFixture(UUID userId, String email, String accessToken, String refreshToken) {}

    @TestConfiguration
    static class MutableClockConfig {
        @Bean
        @Primary
        AdjustableClock testClock() {
            return new AdjustableClock();
        }
    }

    static final class AdjustableClock extends Clock {
        private final AtomicReference<Duration> offset = new AtomicReference<>(Duration.ZERO);

        void advance(Duration delta) {
            offset.updateAndGet(current -> current.plus(delta));
        }

        void resetToNow() {
            offset.set(Duration.ZERO);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.now().plus(offset.get());
        }
    }
}
