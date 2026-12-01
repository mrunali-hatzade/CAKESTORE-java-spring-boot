package com.cakeplatform.api.modules.payment.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InitiateRefundRequest {

    @NotNull(message = "orderId is required")
    private Long orderId;

    private Long originalCollectionId;

    @NotNull(message = "amount is required")
    @DecimalMin(value = "0.01", message = "amount must be greater than zero")
    private BigDecimal amount;

    private String refundMethod; // GATEWAY_REFUND, CASH, MANUAL_UPI

    @NotBlank(message = "reason is required")
    private String reason;

    private String idempotencyKey;

    private String externalReference; // for offline disbursement
}
