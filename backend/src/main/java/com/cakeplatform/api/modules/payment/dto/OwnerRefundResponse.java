package com.cakeplatform.api.modules.payment.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OwnerRefundResponse {
    private Long id;
    private String refundRef;
    private Long orderId;
    private String orderNumber;
    private Long originalCollectionId;
    private BigDecimal requestedAmount;
    private String currency;
    private String refundMethod;
    private String status;
    private String reason;
    private String rejectionReason;
    private String failureMessage;
    private String gatewayRefundId;
    private String idempotencyKey;
    private Long approvedByUserId;
    private Long rejectedByUserId;
    private Instant createdAt;
    private Instant updatedAt;
}
