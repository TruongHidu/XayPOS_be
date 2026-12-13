package com.possaas.modules.inventory.service;

import com.possaas.common.exception.BusinessException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
public class StockDocumentValidationPolicy {
    public static final int MAX_DOCUMENT_LINES = 100;
    private static final BigDecimal MAX_QUANTITY = new BigDecimal("99999999999.999");
    private static final BigDecimal MAX_UNIT_COST = new BigDecimal("999999999999.99");
    private static final BigDecimal MAX_LINE_COST = new BigDecimal("99999999999999.99");
    private static final BigDecimal MAX_DOCUMENT_QUANTITY = new BigDecimal("9999999999999.999");
    private static final BigDecimal MAX_DOCUMENT_COST = new BigDecimal("9999999999999999.99");

    public BigDecimal quantity(BigDecimal value) {
        if (value == null || value.signum() <= 0 || value.compareTo(MAX_QUANTITY) > 0) throw invalidQuantity();
        try { return value.setScale(3, RoundingMode.UNNECESSARY); }
        catch (ArithmeticException failure) { throw invalidQuantity(); }
    }

    public BigDecimal cost(BigDecimal value) {
        if (value == null) return new BigDecimal("0.00");
        if (value.signum() < 0)
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_DOCUMENT_COST", "unitCost cannot be negative");
        if (value.compareTo(MAX_UNIT_COST) > 0)
            throw amountOutOfRange("unitCost exceeds supported precision");
        try { return value.setScale(2, RoundingMode.UNNECESSARY); }
        catch (ArithmeticException failure) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_DOCUMENT_COST", "unitCost supports two decimals");
        }
    }

    public BigDecimal receiptCost(BigDecimal value, boolean allowZeroCost) {
        if (value == null)
            throw new BusinessException(HttpStatus.BAD_REQUEST, "RECEIPT_UNIT_COST_REQUIRED",
                    "unitCost is required for receipt documents");
        BigDecimal normalized = cost(value);
        if (normalized.signum() == 0 && !allowZeroCost)
            throw new BusinessException(HttpStatus.BAD_REQUEST, "RECEIPT_ZERO_COST_CONFIRMATION_REQUIRED",
                    "Confirm allowZeroCost=true to receive items at zero unit cost");
        return normalized;
    }

    public BigDecimal lineTotal(BigDecimal quantity, BigDecimal unitCost) {
        BigDecimal total = quantity.multiply(unitCost).setScale(2, RoundingMode.HALF_UP);
        if (total.compareTo(MAX_LINE_COST) > 0)
            throw amountOutOfRange("Line total cost exceeds supported precision");
        return total;
    }

    public void requireLineCapacity(int currentLineCount) {
        if (currentLineCount >= MAX_DOCUMENT_LINES)
            throw new BusinessException(HttpStatus.BAD_REQUEST, "STOCK_DOCUMENT_LINE_LIMIT_EXCEEDED",
                    "Stock document cannot exceed 100 items");
    }

    public void documentTotals(int lineCount, BigDecimal totalQuantity, BigDecimal totalCost) {
        if (lineCount > MAX_DOCUMENT_LINES)
            throw new BusinessException(HttpStatus.BAD_REQUEST, "STOCK_DOCUMENT_LINE_LIMIT_EXCEEDED",
                    "Stock document cannot exceed 100 items");
        if (totalQuantity.compareTo(MAX_DOCUMENT_QUANTITY) > 0 || totalCost.compareTo(MAX_DOCUMENT_COST) > 0)
            throw amountOutOfRange("Stock document totals exceed supported precision");
    }

    private static BusinessException amountOutOfRange(String message) {
        return new BusinessException(HttpStatus.BAD_REQUEST, "STOCK_DOCUMENT_AMOUNT_OUT_OF_RANGE", message);
    }

    public String note(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public String idempotencyKey(String value) {
        if (value == null || value.isBlank())
            throw new BusinessException(HttpStatus.BAD_REQUEST, "IDEMPOTENCY_KEY_REQUIRED", "Idempotency-Key is required");
        String trimmed = value.trim();
        if (trimmed.length() > 100)
            throw new BusinessException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Idempotency-Key is too long");
        return trimmed;
    }

    public String publicDocumentKey(String value) {
        String key = idempotencyKey(value);
        if (key.toUpperCase(java.util.Locale.ROOT).startsWith(StockAuditAdjustmentOperation.KEY_PREFIX))
            throw new BusinessException(HttpStatus.BAD_REQUEST, "RESERVED_IDEMPOTENCY_NAMESPACE", "Idempotency namespace is reserved for internal stock audits");
        return key;
    }

    private static BusinessException invalidQuantity() {
        return new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_DOCUMENT_QUANTITY",
                "quantity must be positive with at most three decimals");
    }
}
