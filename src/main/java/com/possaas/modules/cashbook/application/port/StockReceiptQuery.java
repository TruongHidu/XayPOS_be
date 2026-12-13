package com.possaas.modules.cashbook.application.port;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
public interface StockReceiptQuery {
    Optional<Receipt> find(UUID restaurantId,UUID documentId);
    record Receipt(UUID id,String documentCode,String documentType,String status,String currencyCode,BigDecimal totalCost) {
        public Receipt(UUID id,String documentCode,String documentType,String status,String currencyCode) {
            this(id,documentCode,documentType,status,currencyCode,null);
        }
    }
}
