package com.possaas.modules.inventory.controller;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;

class StockDocumentConflictHandlerTest {
    @Test
    void translatesKnownConstraintsNumericOverflowAndLeavesUnknownErrorsInternal() {
        assertThat(StockDocumentConflictHandler.translate(constraint("uq_stock_document_idempotency", "23505")).getCode())
                .isEqualTo("IDEMPOTENCY_KEY_REUSED");
        assertThat(StockDocumentConflictHandler.translate(constraint("uq_stock_document_item", "23505")).getCode())
                .isEqualTo("DUPLICATE_STOCK_DOCUMENT_ITEM");
        assertThat(StockDocumentConflictHandler.translate(new OptimisticLockingFailureException("race")).getCode())
                .isEqualTo("CONCURRENT_STOCK_DOCUMENT_UPDATE");
        assertThat(StockDocumentConflictHandler.translate(constraint(null, "23514")).getCode())
                .isEqualTo("CONCURRENT_STOCK_DOCUMENT_UPDATE");

        var overflow = StockDocumentConflictHandler.translate(
                new DataIntegrityViolationException("overflow", new SQLException("numeric field overflow", "22003")));
        assertThat(overflow).isNotNull();
        assertThat(overflow.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(overflow.getCode()).isEqualTo("STOCK_DOCUMENT_AMOUNT_OUT_OF_RANGE");

        assertThat(StockDocumentConflictHandler.translate(constraint("unknown_fk", "23503"))).isNull();
    }

    private static RuntimeException constraint(String name, String sqlState) {
        return new DataIntegrityViolationException("constraint",
                new ConstraintViolationException("constraint", new SQLException("msg", sqlState), name));
    }
}
