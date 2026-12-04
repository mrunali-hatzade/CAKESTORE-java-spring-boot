package com.cakeplatform.api.modules.payment.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CustomerRefundStatusDTO {

    private String orderNumber;
    private String orderStatus;
    private String financialStatus;
    private BigDecimal totalOrderAmount;
    private BigDecimal settledCollections;
    private BigDecimal settledRefunds;
    private BigDecimal refundableCapacity;
    private List<CustomerRefundItemDTO> refundRequests;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CustomerRefundItemDTO {
        private String refundRef;
        private BigDecimal requestedAmount;
        private String status;
        private String reason;
        private String rejectionReason;
        private String refundMethod;
        private Instant createdAt;
        private Instant updatedAt;
    }
}
