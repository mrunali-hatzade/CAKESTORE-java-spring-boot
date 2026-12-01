package com.cakeplatform.api.modules.payment.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RejectRefundRequest {

    @NotBlank(message = "rejectionReason is required")
    private String rejectionReason;
}
