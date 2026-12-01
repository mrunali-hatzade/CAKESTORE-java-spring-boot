package com.cakeplatform.api.modules.payment.ledger;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.user.User;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "order_refund_requests")
@Getter
@Setter
@NoArgsConstructor
public class OrderRefundRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "refund_ref", nullable = false, unique = true, length = 64)
    private String refundRef;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "shop_id", nullable = false)
    private Shop shop;

    @Column(name = "original_collection_id", nullable = false)
    private Long originalCollectionId;

    @Column(nullable = false, length = 10)
    private String currency = "INR";

    @Column(name = "requested_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal requestedAmount;

    @Column(name = "refund_method", nullable = false, length = 30)
    private String refundMethod; // GATEWAY_REFUND, CASH, MANUAL_UPI

    @Column(nullable = false, length = 30)
    private String status = "APPROVED"; // REQUESTED, APPROVED, PROCESSING, PARTIALLY_SETTLED, SETTLED, FAILED, CANCELLED, REJECTED

    @Column(nullable = false, length = 255)
    private String reason;

    @Column(name = "rejection_reason", length = 255)
    private String rejectionReason;

    @Column(name = "failure_message", length = 255)
    private String failureMessage;

    @Column(name = "gateway_refund_id", length = 100)
    private String gatewayRefundId;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "approved_by_user_id")
    private User approvedByUser;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "rejected_by_user_id")
    private User rejectedByUser;

    @Column(name = "idempotency_key", nullable = false, unique = true, length = 120)
    private String idempotencyKey;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
