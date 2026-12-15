package com.possaas.modules.order;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.possaas.common.security.CurrentUser;
import com.possaas.modules.authorization.repository.RoleRepository;
import com.possaas.modules.authorization.service.PermissionService;
import com.possaas.modules.menu.entity.*;
import com.possaas.modules.menu.repository.*;
import com.possaas.modules.order.event.OrderChanged;
import com.possaas.modules.restaurant.entity.Restaurant;
import com.possaas.modules.restaurant.repository.RestaurantRepository;
import com.possaas.modules.subscription.domain.SubscriptionFeatureSnapshot;
import com.possaas.modules.subscription.entity.*;
import com.possaas.modules.subscription.repository.*;
import com.possaas.modules.user.entity.User;
import com.possaas.modules.user.repository.UserRepository;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties = {"spring.jpa.show-sql=false", "app.jobs.subscription-expiration.enabled=false",
        "app.bootstrap.super-admin.enabled=false", "logging.level.root=WARN"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({KitchenItemRejectionIntegrationTest.FixedTime.class, com.possaas.support.CommittedRealtimeEvents.Config.class})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class KitchenItemRejectionIntegrationTest {
    static final Instant NOW = Instant.parse("2026-10-20T08:00:00Z");
    static final String SCHEMA = "it_kitchen_reject_" + UUID.randomUUID().toString().replace("-", "");
    static final Set<String> OWNER_PERMS = Set.of("ORDER_VIEW", "ORDER_CREATE", "ORDER_UPDATE", "ORDER_CANCEL",
            "ORDER_MARK_SERVED", "ORDER_COMPLETE", "KITCHEN_VIEW", "KITCHEN_START_COOKING", "KITCHEN_MARK_READY",
            "KITCHEN_REJECT_ITEM", "MENU_VIEW", "MENU_UPDATE", "MENU_AVAILABILITY_UPDATE", "INVENTORY_VIEW",
            "WAREHOUSE_CREATE", "INVENTORY_RECEIVE", "PAYMENT_CREATE", "PAYMENT_CONFIRM", "REPORT_DETAIL_VIEW");
    static final Set<String> KITCHEN_PERMS = Set.of("ORDER_VIEW", "KITCHEN_VIEW", "KITCHEN_START_COOKING",
            "KITCHEN_MARK_READY", "KITCHEN_REJECT_ITEM", "MENU_AVAILABILITY_UPDATE");
    static final List<String> ALL_FEATURES = List.of("MENU_MANAGEMENT", "ORDER_MANAGEMENT", "POS_QUICK_ORDER",
            "RECIPE_MANAGEMENT", "INVENTORY_MANAGEMENT", "KITCHEN_DISPLAY", "PAYMENT_MANAGEMENT", "DETAIL_REPORT");

    @TestConfiguration
    static class FixedTime {
        @Bean
        @Primary
        Clock kitchenRejectClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    @DynamicPropertySource
    static void isolated(DynamicPropertyRegistry p) {
        String base = System.getenv().getOrDefault("DB_URL", "jdbc:postgresql://localhost:5432/kiot_tay_db");
        String url = base.contains("currentSchema=")
                ? base.replaceAll("currentSchema=[^&]*", "currentSchema=" + SCHEMA)
                : base + (base.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA;
        p.add("spring.datasource.url", () -> url);
        p.add("spring.flyway.schemas", () -> SCHEMA);
        p.add("spring.flyway.default-schema", () -> SCHEMA);
        p.add("spring.jpa.properties.hibernate.default_schema", () -> SCHEMA);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired RestaurantRepository restaurants;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired PermissionService permissionService;
    @Autowired PackagePlanRepository packages;
    @Autowired RestaurantSubscriptionRepository subscriptions;
    @Autowired ItemRepository items;
    @Autowired RecipeRepository recipes;
    @Autowired RecipeItemRepository recipeItems;
    @Autowired com.possaas.support.CommittedRealtimeEvents committed;

    Restaurant restaurant;
    User owner, kitchenStaff;
    RestaurantSubscription subscription;
    Item untrackedDish, trackedDish, ingredient;
    UUID warehouse;

    @BeforeEach
    void setup() throws Exception {
        committed.clear();
        assertThat(jdbc.queryForObject("select current_schema()", String.class)).isEqualTo(SCHEMA);
        restaurant = new Restaurant();
        restaurant.setCode("KREJ" + UUID.randomUUID().toString().replace("-", ""));
        restaurant.setName("Kitchen Reject Test");
        restaurant = restaurants.saveAndFlush(restaurant);

        owner = new User();
        owner.setRestaurantId(restaurant.getId());
        owner.setRoleId(roles.findByCodeAndRestaurantIdIsNull("OWNER").orElseThrow().getId());
        owner.setName("Owner");
        owner.setEmail(UUID.randomUUID() + "@test.example");
        owner.setPasswordHash("fixture");
        owner = users.saveAndFlush(owner);

        kitchenStaff = new User();
        kitchenStaff.setRestaurantId(restaurant.getId());
        kitchenStaff.setRoleId(roles.findByCodeAndRestaurantIdIsNull("KITCHEN").orElseThrow().getId());
        kitchenStaff.setName("Chef");
        kitchenStaff.setEmail(UUID.randomUUID() + "@test.example");
        kitchenStaff.setPasswordHash("fixture");
        kitchenStaff = users.saveAndFlush(kitchenStaff);

        subscription = new RestaurantSubscription();
        subscription.setRestaurantId(restaurant.getId());
        subscription.setPackageId(packages.findByCode("PRO").orElseThrow().getId());
        subscription.setStatus(SubscriptionStatus.ACTIVE);
        subscription.setStartAt(NOW.minusSeconds(60));
        subscription.setEndAt(NOW.plusSeconds(7200));
        subscription.setPriceAmount(BigDecimal.ZERO);
        subscription.setCurrencyCode("VND");
        subscription.setFeatureSnapshot(features(ALL_FEATURES));
        subscription = subscriptions.saveAndFlush(subscription);

        ingredient = createItem("Beef", ItemType.INGREDIENT, "g", true, false, BigDecimal.ZERO, new BigDecimal("200"));
        untrackedDish = createItem("Pho Ga", ItemType.MENU_ITEM, "portion", false, false, new BigDecimal("50000"), new BigDecimal("20000"));
        trackedDish = createItem("Bo Bit Tet", ItemType.MENU_ITEM, "portion", false, true, new BigDecimal("120000"), BigDecimal.ZERO);
        attachRecipe(trackedDish, ingredient, "200", "0");

        warehouse = createWarehouse("MAIN");
        receiveStock(warehouse, ingredient, "1000", "200");
    }

    @AfterAll
    void cleanup() {
        if (!SCHEMA.matches("it_kitchen_reject_[0-9a-f]{32}")) throw new IllegalStateException();
        jdbc.execute("DROP SCHEMA \"" + SCHEMA + "\" CASCADE");
    }

    @Test
    void kitchenRejectsPendingUntrackedAndTrackedItemsWithProperReleaseHistoryAndRealtimeEvents() throws Exception {
        var order = createSubmittedOrder(List.of(
                line(untrackedDish.getId(), "1", "untracked"),
                line(trackedDish.getId(), "1", "tracked"),
                line(untrackedDish.getId(), "1", "keep"))).expect(201);
        balance("1000.000", "200.000", "800.000");
        committed.clear();

        // 1. Kitchen rejects PENDING untracked (SKIPPED) line
        var afterUntracked = call(post(path(order) + "/items/" + order.line(0) + "/reject"),
                Map.of("expectedOrderVersion", order.version(), "reason", "  Hết gà  "),
                kitchenStaff, "KITCHEN", KITCHEN_PERMS).expect(200);
        assertThat(afterUntracked.cache).contains("no-store");
        assertThat(afterUntracked.body.path("totalAmount").decimalValue()).isEqualByComparingTo("170000.00");
        assertThat(afterUntracked.body.at("/items/0/status").asText()).isEqualTo("CANCELLED");
        assertThat(afterUntracked.body.at("/items/0/cancelReason").asText()).isEqualTo("Hết gà");
        assertHistory(order.line(0), "PENDING", "CANCELLED", "Hết gà");
        assertThat(committed.orders).hasSize(1);
        assertThat(committed.orders.getFirst().changes())
                .containsExactlyInAnyOrder(OrderChanged.Change.ITEM_REJECTED, OrderChanged.Change.ITEM_CANCELLED);
        assertThat(committed.orders.getFirst().kitchenRelevant()).isTrue();

        // 2. Kitchen rejects PENDING tracked (RESERVED) line -> releases reservation
        committed.clear();
        var afterTracked = call(post(path(order) + "/items/" + order.line(1) + "/reject"),
                Map.of("expectedOrderVersion", afterUntracked.version(), "reason", "Hết bò"),
                kitchenStaff, "KITCHEN", KITCHEN_PERMS).expect(200);
        assertThat(afterTracked.body.path("totalAmount").decimalValue()).isEqualByComparingTo("50000.00");
        balance("1000.000", "0.000", "1000.000");
        assertThat(allocationStatus(order.line(1))).isEqualTo("RELEASED");
        assertThat(recipeUseCount()).isZero();
        assertHistory(order.line(1), "PENDING", "CANCELLED", "Hết bò");
        assertThat(committed.orders).hasSize(1);
        assertThat(committed.orders.getFirst().changes())
                .containsExactlyInAnyOrder(OrderChanged.Change.ITEM_REJECTED, OrderChanged.Change.ITEM_CANCELLED);
    }

    @Test
    void cookingUntrackedCanBeRejectedByKitchenWhileCookingConsumedRequiresOrderCancelAndPreservesLedger() throws Exception {
        var order = createSubmittedOrder(List.of(
                line(untrackedDish.getId(), "1", "untracked"),
                line(trackedDish.getId(), "1", "tracked-reject"),
                line(trackedDish.getId(), "1", "tracked-cancel"),
                line(untrackedDish.getId(), "1", "served"))).expect(201);

        // Start cooking on first 3 lines (line 0 SKIPPED, line 1 CONSUMED 200g, line 2 CONSUMED 200g)
        order = startCooking(order, 0);
        order = startCooking(order, 1);
        order = startCooking(order, 2);
        balance("600.000", "0.000", "600.000");
        assertThat(recipeUseCount()).isEqualTo(2);

        // Kitchen rejects COOKING untracked (SKIPPED) -> 200
        order = call(post(path(order) + "/items/" + order.line(0) + "/reject"),
                Map.of("expectedOrderVersion", order.version(), "reason", "Thiếu hành"),
                kitchenStaff, "KITCHEN", KITCHEN_PERMS).expect(200);
        assertThat(order.body.at("/items/0/status").asText()).isEqualTo("CANCELLED");
        assertHistory(order.line(0), "COOKING", "CANCELLED", "Thiếu hành");

        // Kitchen tries to reject COOKING tracked (CONSUMED) -> 403 because lacks ORDER_CANCEL
        call(post(path(order) + "/items/" + order.line(1) + "/reject"),
                Map.of("expectedOrderVersion", order.version(), "reason", "Cháy thịt"),
                kitchenStaff, "KITCHEN", KITCHEN_PERMS).error(403, "FORBIDDEN");

        // Manager/Owner with ORDER_CANCEL rejects COOKING tracked (CONSUMED) via /reject -> 200, keeps CONSUMED
        order = call(post(path(order) + "/items/" + order.line(1) + "/reject"),
                Map.of("expectedOrderVersion", order.version(), "reason", "Cháy thịt"),
                owner, "OWNER", OWNER_PERMS).expect(200);
        assertThat(order.body.at("/items/1/status").asText()).isEqualTo("CANCELLED");
        assertThat(allocationStatus(order.line(1))).isEqualTo("CONSUMED");
        assertHistory(order.line(1), "COOKING", "CANCELLED", "Cháy thịt");
        String rejectAudit = jdbc.queryForObject(
                "select after_data::text from audit_logs where restaurant_id=? and action_code='KITCHEN_ITEM_REJECTED' and after_data->>'rejectedOrderItemId'=? order by created_at desc limit 1",
                String.class, restaurant.getId(), order.line(1).toString());
        assertThat(rejectAudit).contains("\"inventoryConsumed\": true").contains("\"fromStatus\": \"COOKING\"");

        // Manager/Owner cancels COOKING tracked (CONSUMED) via /cancel -> 200, keeps CONSUMED
        order = call(post(path(order) + "/items/" + order.line(2) + "/cancel"),
                Map.of("expectedVersion", order.version(), "reason", "Khách đổi ý khi đang nấu"),
                owner, "OWNER", OWNER_PERMS).expect(200);
        assertThat(order.body.at("/items/2/status").asText()).isEqualTo("CANCELLED");
        assertThat(allocationStatus(order.line(2))).isEqualTo("CONSUMED");
        assertHistory(order.line(2), "COOKING", "CANCELLED", "Khách đổi ý khi đang nấu");

        // Ledger and balance untouched (no restock; 400g remains consumed as wastage)
        balance("600.000", "0.000", "600.000");
        assertThat(recipeUseCount()).isEqualTo(2);
        assertThat(order.body.path("totalAmount").decimalValue()).isEqualByComparingTo("50000.00");

        // Serve remaining line, pay exact remaining total, and complete order -> inventory.validate passes!
        order = startCooking(order, 3);
        order = call(post(path(order) + "/items/" + order.line(3) + "/mark-ready"),
                Map.of("expectedOrderVersion", order.version()), owner, "OWNER", OWNER_PERMS).expect(200);
        order = call(post(path(order) + "/items/" + order.line(3) + "/mark-served"),
                Map.of("expectedOrderVersion", order.version()), owner, "OWNER", OWNER_PERMS).expect(200);
        call(post(path(order) + "/payments").header("Idempotency-Key", UUID.randomUUID().toString()),
                Map.of("expectedOrderVersion", order.version(), "paymentMethod", "CASH", "amount", new BigDecimal("50000.00")),
                owner, "OWNER", OWNER_PERMS).expect(201);
        order = call(get(path(order)), null, owner, "OWNER", OWNER_PERMS).expect(200);
        var completed = call(post(path(order) + "/complete"),
                Map.of("expectedVersion", order.version()), owner, "OWNER", OWNER_PERMS).expect(200);
        assertThat(completed.body.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(completed.body.path("totalAmount").decimalValue()).isEqualByComparingTo("50000.00");

        // Reference margin report excludes all 3 cancelled lines and counts only the 1 served line (50,000 sales / 20,000 cost)
        var margin = call(get("/api/v1/reports/reference-margin/summary")
                        .param("fromDate", "2026-10-20").param("toDate", "2026-10-20"),
                null, owner, "OWNER", OWNER_PERMS).expect(200);
        assertThat(margin.body.at("/data/completedOrderCount").asInt()).isEqualTo(1);
        assertThat(margin.body.at("/data/netSalesAmount").decimalValue()).isEqualByComparingTo("50000.00");
        assertThat(margin.body.at("/data/coveredReferenceCostAmount").decimalValue()).isEqualByComparingTo("20000.00");
    }

    @Test
    void rejectingLastLiveLineCancelsRootOrderMarksOutOfStockIdempotentlyAndEnforcesAvailabilityDeny() throws Exception {
        var order = createSubmittedOrder(List.of(line(untrackedDish.getId(), "1", "only"))).expect(201);
        committed.clear();

        // Explicit DENY of MENU_AVAILABILITY_UPDATE blocks markOutOfStock=true
        Set<String> withoutAvailability = Set.of("KITCHEN_REJECT_ITEM", "KITCHEN_VIEW");
        call(post(path(order) + "/items/" + order.line(0) + "/reject"),
                Map.of("expectedOrderVersion", order.version(), "reason", "Hết món", "markOutOfStock", true),
                kitchenStaff, "KITCHEN", withoutAvailability).error(403, "FORBIDDEN");
        assertThat(items.findById(untrackedDish.getId()).orElseThrow().getAvailabilityStatus())
                .isEqualTo(AvailabilityStatus.AVAILABLE);

        // Real DB effective permissions for KITCHEN include both KITCHEN_REJECT_ITEM and MENU_AVAILABILITY_UPDATE
        Set<String> effectiveKitchen = permissionService.getEffectivePermissionCodes(kitchenStaff.getId());
        assertThat(effectiveKitchen).contains("KITCHEN_REJECT_ITEM", "MENU_AVAILABILITY_UPDATE");

        var rejected = call(post(path(order) + "/items/" + order.line(0) + "/reject"),
                Map.of("expectedOrderVersion", order.version(), "reason", "Hết món", "markOutOfStock", true),
                kitchenStaff, "KITCHEN", effectiveKitchen).expect(200);
        assertThat(rejected.body.path("status").asText()).isEqualTo("CANCELLED");
        assertThat(rejected.body.path("totalAmount").decimalValue()).isEqualByComparingTo("0.00");
        assertThat(items.findById(untrackedDish.getId()).orElseThrow().getAvailabilityStatus())
                .isEqualTo(AvailabilityStatus.OUT_OF_STOCK);
        assertThat(committed.orders).hasSize(1);
        assertThat(committed.orders.getFirst().changes()).containsExactlyInAnyOrder(
                OrderChanged.Change.ITEM_REJECTED, OrderChanged.Change.ITEM_CANCELLED, OrderChanged.Change.CANCELLED);

        long rejectAudits = auditCount("KITCHEN_ITEM_REJECTED");
        long menuAudits = auditCount("MENU_ITEM_AVAILABILITY_CHANGED");
        // Idempotent retry even with stale version succeeds without extra audits or mutations
        var replay = call(post(path(order) + "/items/" + order.line(0) + "/reject"),
                Map.of("expectedOrderVersion", 0L, "reason", "retry", "markOutOfStock", true),
                kitchenStaff, "KITCHEN", effectiveKitchen).expect(200);
        assertThat(replay.body).isEqualTo(rejected.body);
        assertThat(auditCount("KITCHEN_ITEM_REJECTED")).isEqualTo(rejectAudits);
        assertThat(auditCount("MENU_ITEM_AVAILABILITY_CHANGED")).isEqualTo(menuAudits);
    }

    @Test
    void rejectionEnforcesReadyServedPaidVersionPermissionAndFeatureGuards() throws Exception {
        var order = createSubmittedOrder(List.of(
                line(untrackedDish.getId(), "1", "ready"),
                line(untrackedDish.getId(), "1", "served"),
                line(untrackedDish.getId(), "1", "pending"))).expect(201);

        // Stale expectedOrderVersion -> 409 CONCURRENT_ORDER_UPDATE
        call(post(path(order) + "/items/" + order.line(2) + "/reject"),
                Map.of("expectedOrderVersion", order.version() + 9, "reason", "stale"),
                kitchenStaff, "KITCHEN", KITCHEN_PERMS).error(409, "CONCURRENT_ORDER_UPDATE");

        // Missing permission -> 403
        call(post(path(order) + "/items/" + order.line(2) + "/reject"),
                Map.of("expectedOrderVersion", order.version(), "reason", "no perm"),
                kitchenStaff, "KITCHEN", Set.of("KITCHEN_VIEW")).error(403, "FORBIDDEN");

        // Missing KITCHEN_DISPLAY feature -> 403
        setFeatures(ALL_FEATURES.stream().filter(f -> !f.equals("KITCHEN_DISPLAY")).toList());
        call(post(path(order) + "/items/" + order.line(2) + "/reject"),
                Map.of("expectedOrderVersion", order.version(), "reason", "no feature"),
                kitchenStaff, "KITCHEN", KITCHEN_PERMS).error(403, "FEATURE_NOT_ENTITLED");
        setFeatures(ALL_FEATURES);

        // Advance line 0 -> READY, line 1 -> SERVED; both must return 409 ORDER_ITEM_NOT_EDITABLE
        order = startCooking(order, 0);
        order = call(post(path(order) + "/items/" + order.line(0) + "/mark-ready"),
                Map.of("expectedOrderVersion", order.version()), owner, "OWNER", OWNER_PERMS).expect(200);
        order = startCooking(order, 1);
        order = call(post(path(order) + "/items/" + order.line(1) + "/mark-ready"),
                Map.of("expectedOrderVersion", order.version()), owner, "OWNER", OWNER_PERMS).expect(200);
        order = call(post(path(order) + "/items/" + order.line(1) + "/mark-served"),
                Map.of("expectedOrderVersion", order.version()), owner, "OWNER", OWNER_PERMS).expect(200);

        call(post(path(order) + "/items/" + order.line(0) + "/reject"),
                Map.of("expectedOrderVersion", order.version(), "reason", "already ready"),
                kitchenStaff, "KITCHEN", KITCHEN_PERMS).error(409, "ORDER_ITEM_NOT_EDITABLE");
        call(post(path(order) + "/items/" + order.line(1) + "/reject"),
                Map.of("expectedOrderVersion", order.version(), "reason", "already served"),
                kitchenStaff, "KITCHEN", KITCHEN_PERMS).error(409, "ORDER_ITEM_NOT_EDITABLE");

        // Paid order -> 409 ORDER_HAS_FINANCIAL_OBLIGATIONS
        call(post(path(order) + "/payments").header("Idempotency-Key", UUID.randomUUID().toString()),
                Map.of("expectedOrderVersion", order.version(), "paymentMethod", "CASH", "amount", order.body.path("totalAmount").decimalValue()),
                owner, "OWNER", OWNER_PERMS).expect(201);
        order = call(get(path(order)), null, owner, "OWNER", OWNER_PERMS).expect(200);
        call(post(path(order) + "/items/" + order.line(2) + "/reject"),
                Map.of("expectedOrderVersion", order.version(), "reason", "paid"),
                kitchenStaff, "KITCHEN", KITCHEN_PERMS).error(409, "ORDER_HAS_FINANCIAL_OBLIGATIONS");
    }

    private Reply startCooking(Reply order, int index) throws Exception {
        return call(post(path(order) + "/items/" + order.line(index) + "/start-cooking"),
                Map.of("expectedOrderVersion", order.version()), kitchenStaff, "KITCHEN", KITCHEN_PERMS).expect(200);
    }

    private Reply createSubmittedOrder(List<Map<String, Object>> lines) throws Exception {
        var req = new LinkedHashMap<String, Object>();
        req.put("serviceType", "TAKEAWAY");
        req.put("sourceChannel", "CASHIER");
        req.put("submissionMode", "SUBMIT");
        req.put("items", lines);
        return call(post("/api/v1/orders").header("Idempotency-Key", UUID.randomUUID().toString()),
                req, owner, "OWNER", OWNER_PERMS);
    }

    private Map<String, Object> line(UUID itemId, String qty, String note) {
        return Map.of("itemId", itemId, "quantity", new BigDecimal(qty), "note", note);
    }

    private Item createItem(String name, ItemType type, String unit, boolean trackInventory,
                            boolean recipeEnabled, BigDecimal salePrice, BigDecimal costPrice) {
        var item = new Item();
        item.initialize(restaurant.getId(), NOW);
        item.setName(name);
        item.setItemType(type);
        item.setBaseUnit(unit);
        item.setTrackInventory(trackInventory);
        item.setRecipeEnabled(recipeEnabled);
        item.setSalePrice(salePrice);
        item.setCostPrice(costPrice);
        item.setCostConfigured(costPrice.signum() > 0);
        return items.saveAndFlush(item);
    }

    private void attachRecipe(Item food, Item ing, String qty, String waste) {
        var recipe = new Recipe();
        recipe.initialize(restaurant.getId(), food.getId(), 1, BigDecimal.ONE, food.getBaseUnit(), NOW);
        recipe = recipes.saveAndFlush(recipe);
        var part = new RecipeItem();
        part.initialize(restaurant.getId(), recipe.getId(), ing, new BigDecimal(qty), new BigDecimal(waste), NOW);
        recipeItems.saveAndFlush(part);
    }

    private UUID createWarehouse(String code) throws Exception {
        return call(post("/api/v1/inventory/warehouses"), Map.of("code", code, "name", code),
                owner, "OWNER", OWNER_PERMS).expect(201).id();
    }

    private void receiveStock(UUID target, Item ing, String qty, String unitCost) throws Exception {
        var draft = call(post("/api/v1/inventory/stock-documents").header("Idempotency-Key", UUID.randomUUID().toString()),
                Map.of("documentType", "RECEIPT", "warehouseId", target,
                        "items", List.of(Map.of("ingredientId", ing.getId(), "quantity", new BigDecimal(qty),
                                "unitCost", new BigDecimal(unitCost)))),
                owner, "OWNER", OWNER_PERMS).expect(201);
        call(post("/api/v1/inventory/stock-documents/" + draft.id() + "/confirm"),
                Map.of("expectedVersion", draft.version()), owner, "OWNER", OWNER_PERMS).expect(200);
    }

    private void balance(String physical, String reserved, String available) throws Exception {
        var reply = call(get("/api/v1/inventory/warehouses/" + warehouse + "/balances/" + ingredient.getId()),
                null, owner, "OWNER", OWNER_PERMS).expect(200);
        assertThat(reply.body.path("quantity").decimalValue()).isEqualByComparingTo(physical);
        assertThat(reply.body.path("reservedQuantity").decimalValue()).isEqualByComparingTo(reserved);
        assertThat(reply.body.path("availableQuantity").decimalValue()).isEqualByComparingTo(available);
    }

    private String allocationStatus(UUID orderItemId) {
        return jdbc.queryForObject(
                "select status from order_item_inventory_allocations where restaurant_id=? and order_item_id=?",
                String.class, restaurant.getId(), orderItemId);
    }

    private long recipeUseCount() {
        return jdbc.queryForObject(
                "select count(*) from inventory_transactions where restaurant_id=? and transaction_type='RECIPE_USE'",
                Long.class, restaurant.getId());
    }

    private long auditCount(String actionCode) {
        return jdbc.queryForObject(
                "select count(*) from audit_logs where restaurant_id=? and action_code=?",
                Long.class, restaurant.getId(), actionCode);
    }

    private void assertHistory(UUID lineId, String from, String to, String note) {
        var row = jdbc.queryForMap(
                "select from_status, to_status, note from order_item_status_history where restaurant_id=? and order_item_id=? order by change_sequence desc limit 1",
                restaurant.getId(), lineId);
        assertThat(row.get("from_status")).isEqualTo(from);
        assertThat(row.get("to_status")).isEqualTo(to);
        assertThat(row.get("note")).isEqualTo(note);
    }

    private Map<String, Object> features(List<String> codes) {
        return new SubscriptionFeatureSnapshot(1, "PRO",
                codes.stream().map(c -> new SubscriptionFeatureSnapshot.FeatureGrant(c, Map.of())).toList(), NOW).toMap();
    }

    private void setFeatures(List<String> codes) {
        subscription.setFeatureSnapshot(features(codes));
        subscription = subscriptions.saveAndFlush(subscription);
    }

    private String path(Reply order) {
        return "/api/v1/orders/" + order.id();
    }

    private Reply call(MockHttpServletRequestBuilder request, Object body, User actorUser,
                       String roleCode, Set<String> perms) throws Exception {
        if (body != null) request.content(json.writeValueAsString(body));
        var actor = new CurrentUser(actorUser.getId(), restaurant.getId(), actorUser.getEmail(), roleCode, perms);
        var auth = new UsernamePasswordAuthenticationToken(actor, null,
                perms.stream().map(SimpleGrantedAuthority::new).toList());
        var response = mvc.perform(request.contentType(MediaType.APPLICATION_JSON).with(authentication(auth)))
                .andReturn().getResponse();
        return new Reply(response.getStatus(),
                response.getContentAsString().isBlank() ? json.createObjectNode() : json.readTree(response.getContentAsString()),
                response.getHeader("Cache-Control"));
    }

    record Reply(int status, JsonNode body, String cache) {
        UUID id() { return UUID.fromString(body.path("id").asText()); }
        UUID line(int index) { return UUID.fromString(body.at("/items/" + index + "/id").asText()); }
        long version() { return body.path("version").asLong(); }
        Reply expect(int code) { assertThat(status).as(body.toString()).isEqualTo(code); return this; }
        Reply error(int code, String errCode) {
            expect(code);
            assertThat(body.path("code").asText()).isEqualTo(errCode);
            return this;
        }
    }
}
