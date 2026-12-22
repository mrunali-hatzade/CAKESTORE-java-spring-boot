package com.cakeplatform.api.modules.subscription.dto;

import com.cakeplatform.api.modules.subscription.SubscriptionStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class QueuedSubscriptionResponse {
    private Long id;
    private Long planId;
    private String planName;
    private BigDecimal price;
    private String billingCycle;
    private LocalDateTime startDate;
    private LocalDateTime expiryDate;
    private SubscriptionStatus status;
}
