package com.possaas.modules.cashbook.dto;

import java.util.List;

public record CashbookStockReceiptPaymentSummariesResponse(
    String timezone,
    String currencyCode,
    List<CashbookStockReceiptResponse> items
) {}
