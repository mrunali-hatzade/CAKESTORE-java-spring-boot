package com.cakeplatform.api.modules.shop.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DailyFulfillmentItemResponse {
    private Long id;
    private String orderNumber;
    private String customerName;
    private String customerPhone;
    private String customerEmail;
    private boolean isDelivery;
    private String fulfillmentMethod;
    private String deliveryAddress;
    private String deliveryTimeSlot;
    private LocalDate deliveryDate;
    private String orderStatus;
    private String paymentStatus;
    private String paymentMethod;
    private String orderSource;
    private BigDecimal totalAmount;
    private int itemCount;
    private String summaryText;
    private String cakeMessage;
    private LocalDateTime createdAt;
}
