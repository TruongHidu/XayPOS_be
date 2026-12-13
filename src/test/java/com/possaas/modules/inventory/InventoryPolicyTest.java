package com.possaas.modules.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.possaas.common.exception.BusinessException;
import com.possaas.modules.inventory.dto.StockDocumentRequests;
import com.possaas.modules.inventory.entity.InventoryBalance;
import com.possaas.modules.inventory.entity.StockDocumentType;
import com.possaas.modules.inventory.service.InventoryBalancePolicy;
import com.possaas.modules.inventory.service.InventoryValidationPolicy;
import com.possaas.modules.inventory.service.StockDocumentRequestHasher;
import com.possaas.modules.inventory.service.StockDocumentValidationPolicy;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class InventoryPolicyTest {
    private final InventoryBalancePolicy balancePolicy = new InventoryBalancePolicy();
    private final InventoryValidationPolicy validation = new InventoryValidationPolicy();
    private final StockDocumentValidationPolicy docValidation = new StockDocumentValidationPolicy();
    private final StockDocumentRequestHasher hasher = new StockDocumentRequestHasher();

    @Test
    void normalizesWarehouseValuesAndPreservesExactThresholdScale() {
        assertThat(validation.code(" kho-a ")).isEqualTo("KHO-A");
        assertThat(validation.name(" Kho chính ")).isEqualTo("Kho chính");
        assertThat(validation.threshold(new BigDecimal("10.125"))).isEqualByComparingTo("10.125");
        assertThatThrownBy(() -> validation.threshold(new BigDecimal("1.0001")))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo("VALIDATION_ERROR");
        assertThatThrownBy(() -> validation.threshold(new BigDecimal("-1")))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo("VALIDATION_ERROR");
    }

    @Test
    void distinguishesLogicalAndExistingOptimisticVersions() {
        balancePolicy.requireLogicalVersion(null);
        assertThatThrownBy(() -> balancePolicy.requireLogicalVersion(0L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo("CONCURRENT_INVENTORY_UPDATE");

        InventoryBalance balance = new InventoryBalance();
        balancePolicy.requireExistingVersion(balance, 0L);
        assertThatThrownBy(() -> balancePolicy.requireExistingVersion(balance, null))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo("CONCURRENT_INVENTORY_UPDATE");
        assertThatThrownBy(() -> balancePolicy.requireExistingVersion(balance, 1L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo("CONCURRENT_INVENTORY_UPDATE");
    }

    @Test
    void enforcesReceiptUnitCostOverflowAndLineLimitRules() {
        assertThatThrownBy(() -> docValidation.receiptCost(null, false))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo("RECEIPT_UNIT_COST_REQUIRED");
        assertThatThrownBy(() -> docValidation.receiptCost(BigDecimal.ZERO, false))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo("RECEIPT_ZERO_COST_CONFIRMATION_REQUIRED");
        assertThat(docValidation.receiptCost(BigDecimal.ZERO, true)).isEqualByComparingTo("0.00");
        assertThat(docValidation.receiptCost(new BigDecimal("12.50"), false)).isEqualByComparingTo("12.50");

        assertThatThrownBy(() -> docValidation.lineTotal(new BigDecimal("1000000.000"), new BigDecimal("1000000000.00")))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo("STOCK_DOCUMENT_AMOUNT_OUT_OF_RANGE");
        assertThatThrownBy(() -> docValidation.documentTotals(101, BigDecimal.ONE, BigDecimal.ONE))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo("STOCK_DOCUMENT_LINE_LIMIT_EXCEEDED");
        assertThatThrownBy(() -> docValidation.requireLineCapacity(100))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo("STOCK_DOCUMENT_LINE_LIMIT_EXCEEDED");
    }

    @Test
    void requestHasherDistinguishesNullZeroAndAllowZeroCost() {
        UUID warehouse = UUID.randomUUID();
        UUID item = UUID.randomUUID();
        var nullCost = new StockDocumentRequests.Create(StockDocumentType.ISSUE, warehouse, null,
                List.of(new StockDocumentRequests.Line(item, BigDecimal.ONE, null, null, null, null, null)));
        var zeroCost = new StockDocumentRequests.Create(StockDocumentType.ISSUE, warehouse, null,
                List.of(new StockDocumentRequests.Line(item, BigDecimal.ONE, BigDecimal.ZERO, null, null, null, false)));
        var allowedZero = new StockDocumentRequests.Create(StockDocumentType.ISSUE, warehouse, null,
                List.of(new StockDocumentRequests.Line(item, BigDecimal.ONE, BigDecimal.ZERO, null, null, null, true)));

        assertThat(hasher.hash(nullCost)).isNotEqualTo(hasher.hash(zeroCost));
        assertThat(hasher.hash(zeroCost)).isNotEqualTo(hasher.hash(allowedZero));
    }
}
