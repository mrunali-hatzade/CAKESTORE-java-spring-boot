package com.cakeplatform.api.modules.shop.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DailyOperationsSummaryResponse {
    private LocalDate selectedDate;
    private String shopTimezone;
    
    // 1. Orders Booked on Selected Date
    private long bookedOrdersCount;
    private BigDecimal bookedOrdersGrossValue;
    
    // 2. Fulfillment Scheduled for Selected Date
    private long scheduledFulfillmentCount;
    private long scheduledDeliveriesCount;
    private long scheduledPickupsCount;
    private long pendingFulfillmentCount;
    private long completedFulfillmentCount;
    
    // 3. Realized Fulfilled Order Value for Selected Date
    private BigDecimal fulfilledOrdersValue;
    
    // 4. Payments Collected Context (Financial Integrity: Distinguishing verified vs pending)
    private BigDecimal paymentsCollected;
    private boolean paymentsCollectedSupported; // false when payment ledger does not support partials/splits
    private String paymentCollectionNote;
    
    // 5. Outstanding Balance Context
    private BigDecimal outstandingBalance;
    private boolean outstandingBalanceSupported;
    private String balanceCalculationNote;
    private long unpaidOrdersCount;
}
