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

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Append-only, immutable retail financial ledger entry.
 * Protected against UPDATE and DELETE at the PostgreSQL trigger level (fn_ledger_immutable).
 */
@Entity
@Table(name = "order_payment_transactions")
@Getter
@Setter
@NoArgsConstructor
public class OrderPaymentTransaction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "transaction_ref", nullable = false, unique = true, length = 64)
    private String transactionRef;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false, updatable = false)
    private Order order;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "shop_id", nullable = false, updatable = false)
    private Shop shop;

    @Column(name = "intent_id", updatable = false)
    private Long intentId;

    @Column(name = "refund_request_id", updatable = false)
    private Long refundRequestId;

    @Column(nullable = false, precision = 12, scale = 2, updatable = false)
    private BigDecimal amount;

    @Column(nullable = false, length = 10, updatable = false)
    private String currency = "INR";

    @Column(name = "entry_type", nullable = false, length = 30, updatable = false)
    private String entryType; // COLLECTION, REFUND, CORRECTION_REVERSAL

    @Column(name = "payment_method", nullable = false, length = 30, updatable = false)
    private String paymentMethod; // ONLINE_GATEWAY, CASH, MANUAL_UPI, CARD_POS, UNKNOWN_LEGACY

    @Column(name = "collection_purpose", nullable = false, length = 30, updatable = false)
    private String collectionPurpose = "FULL_OR_BALANCE";

    @Column(name = "original_collection_id", updatable = false)
    private Long originalCollectionId;

    @Column(name = "gateway_provider", nullable = false, length = 30, updatable = false)
    private String gatewayProvider;

    @Column(name = "gateway_order_id", length = 100, updatable = false)
    private String gatewayOrderId;

    @Column(name = "gateway_payment_id", length = 100, updatable = false)
    private String gatewayPaymentId;

    @Column(name = "gateway_refund_id", length = 100, updatable = false)
    private String gatewayRefundId;

    @Column(name = "external_reference", length = 120, updatable = false)
    private String externalReference;

    @Column(name = "idempotency_key", nullable = false, unique = true, length = 120, updatable = false)
    private String idempotencyKey;

    @Column(nullable = false, length = 40, updatable = false)
    private String provenance = "MANUAL_RECORDED";

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "recorded_by_user_id", updatable = false)
    private User recordedByUser;

    @Column(name = "effective_at", nullable = false, updatable = false)
    private Instant effectiveAt;

    @Column(length = 255, updatable = false)
    private String notes;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
