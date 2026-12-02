package com.possaas.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TrialPackageMigrationIntegrationTest {
    private static final String CONTEXT_SCHEMA = "it_trialctx_" + UUID.randomUUID().toString().replace("-", "");

    @DynamicPropertySource
    static void isolatedContext(DynamicPropertyRegistry properties) {
        String base = System.getenv().getOrDefault("DB_URL", "jdbc:postgresql://localhost:5432/kiot_tay_db");
        String url = base.contains("currentSchema=")
            ? base.replaceAll("currentSchema=[^&]*", "currentSchema=" + CONTEXT_SCHEMA)
            : base + (base.contains("?") ? "&" : "?") + "currentSchema=" + CONTEXT_SCHEMA;
        properties.add("spring.datasource.url", () -> url);
        properties.add("spring.flyway.schemas", () -> CONTEXT_SCHEMA);
        properties.add("spring.datasource.hikari.schema", () -> CONTEXT_SCHEMA);
        properties.add("spring.flyway.default-schema", () -> CONTEXT_SCHEMA);
        properties.add("spring.jpa.properties.hibernate.default_schema", () -> CONTEXT_SCHEMA);
    }

    @Autowired DataSource dataSource;

    @AfterAll
    void dropContextSchema() throws Exception {
        assertThat(CONTEXT_SCHEMA).matches("it_trialctx_[0-9a-f]{32}");
        try (Connection connection = dataSource.getConnection(); Statement sql = connection.createStatement()) {
            sql.execute("DROP SCHEMA IF EXISTS \"" + CONTEXT_SCHEMA + "\" CASCADE");
        }
    }

    @Test
    void v53SeedsNonPurchasableFullFeatureTrialWithMaxSixStaffWithoutAlteringPaidPackages() throws Exception {
        String schema = "it_trial_" + UUID.randomUUID().toString().replace("-", "");
        String prefix = "\"" + schema + "\".";
        try (Connection connection = dataSource.getConnection(); Statement sql = connection.createStatement()) {
            sql.execute("CREATE SCHEMA \"" + schema + "\"");
            try {
                Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration").target("52").load().migrate();

                Set<String> basicBefore = featureCodes(sql, prefix, "BASIC");
                Set<String> proBefore = featureCodes(sql, prefix, "PRO");
                Set<String> premiumBefore = featureCodes(sql, prefix, "PREMIUM");
                Set<String> activeFeatures = activeFeatureCodes(sql, prefix);

                Flyway upgrade = Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration").target("53").load();
                upgrade.migrate();

                try (var rs = sql.executeQuery(
                    "SELECT name, price_amount, currency_code, billing_cycle_months, is_active, max_staff, purchasable "
                        + "FROM " + prefix + "packages WHERE code = 'TRIAL'")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString("name")).isEqualTo("Dùng thử");
                    assertThat(rs.getBigDecimal("price_amount")).isEqualByComparingTo(BigDecimal.ZERO);
                    assertThat(rs.getString("currency_code").trim()).isEqualTo("VND");
                    assertThat(rs.getShort("billing_cycle_months")).isEqualTo((short) 1);
                    assertThat(rs.getBoolean("is_active")).isTrue();
                    assertThat(rs.getLong("max_staff")).isEqualTo(6L);
                    assertThat(rs.getBoolean("purchasable")).isFalse();
                }

                assertThat(featureCodes(sql, prefix, "TRIAL")).isEqualTo(activeFeatures);

                for (String paid : Set.of("BASIC", "PRO", "PREMIUM")) {
                    try (var rs = sql.executeQuery("SELECT purchasable FROM " + prefix + "packages WHERE code = '" + paid + "'")) {
                        assertThat(rs.next()).isTrue();
                        assertThat(rs.getBoolean("purchasable")).isTrue();
                    }
                }
                assertThat(featureCodes(sql, prefix, "BASIC")).isEqualTo(basicBefore);
                assertThat(featureCodes(sql, prefix, "PRO")).isEqualTo(proBefore);
                assertThat(featureCodes(sql, prefix, "PREMIUM")).isEqualTo(premiumBefore);

                assertThat(upgrade.migrate().migrationsExecuted).isZero();
            } finally {
                if (!schema.matches("it_trial_[0-9a-f]{32}")) throw new IllegalStateException("Unsafe test schema");
                sql.execute("DROP SCHEMA \"" + schema + "\" CASCADE");
            }
        }
    }

    private static Set<String> featureCodes(Statement sql, String prefix, String packageCode) throws Exception {
        var result = new HashSet<String>();
        try (var rows = sql.executeQuery("SELECT f.code FROM " + prefix + "package_features pf JOIN "
            + prefix + "packages p ON p.id = pf.package_id JOIN " + prefix
            + "features f ON f.id = pf.feature_id WHERE p.code = '" + packageCode + "'")) {
            while (rows.next()) result.add(rows.getString(1));
        }
        return result;
    }

    private static Set<String> activeFeatureCodes(Statement sql, String prefix) throws Exception {
        var result = new HashSet<String>();
        try (var rows = sql.executeQuery("SELECT code FROM " + prefix + "features WHERE is_active = TRUE")) {
            while (rows.next()) result.add(rows.getString(1));
        }
        return result;
    }
}
