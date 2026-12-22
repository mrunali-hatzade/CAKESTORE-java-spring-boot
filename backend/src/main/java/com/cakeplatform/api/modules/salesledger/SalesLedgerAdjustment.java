package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.user.User;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "sales_ledger_adjustments")
@Getter
@Setter
@NoArgsConstructor
public class SalesLedgerAdjustment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "shop_id", nullable = false)
    private Shop shop;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sales_entry_id", nullable = false)
    private SalesEntry salesEntry;

    @Column(name = "adjustment_type", nullable = false, length = 32)
    private String adjustmentType; // REFUND, VOID, CORRECTION

    @Column(name = "amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal amount = BigDecimal.ZERO;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "source_transaction_id")
    private OrderPaymentTransaction sourceTransaction;

    @Column(name = "reason", length = 500)
    private String reason;

    @Column(name = "refund_responsibility", length = 32)
    private String refundResponsibility;

    @Column(name = "issued_by", length = 64)
    private String issuedBy;

    @Column(name = "refund_payment_method", length = 32)
    private String refundPaymentMethod;

    @Column(name = "refunded_at")
    private Instant refundedAt;

    @Column(name = "external_refund_reference", length = 128)
    private String externalRefundReference;

    @Column(name = "is_goodwill_override", nullable = false)
    private Boolean isGoodwillOverride = false;

    @Column(name = "settlement_category", length = 32)
    private String settlementCategory;

    @Column(name = "settlement_provider", length = 32)
    private String settlementProvider;

    @Column(name = "idempotency_key", length = 128)
    private String idempotencyKey;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "recorded_by_user_id")
    private User recordedByUser;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @PrePersist
    void onCreate() {
        if (this.createdAt == null) this.createdAt = Instant.now();
    }
}
