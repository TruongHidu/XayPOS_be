package com.possaas.modules.cashbook.dto;

import java.util.List;

public record CashbookStockReceiptPaymentsResponse(
    String timezone,
    String currencyCode,
    CashbookStockReceiptResponse receipt,
    List<CashbookExpenseResponse> expenses
) {}
