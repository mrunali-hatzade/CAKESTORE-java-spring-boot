package com.cakeplatform.api.modules.payment.audit.backfill;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.payment.Payment;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction;
import com.cakeplatform.api.modules.shop.Shop;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Append-only persistent per-record backfill execution audit row.
 * Protected against UPDATE and DELETE at the PostgreSQL trigger level (trg_bear_immutable).
 */
@Entity
@Table(name = "backfill_execution_audit_records")
@Getter
@Setter
@NoArgsConstructor
public class BackfillExecutionAuditRecordEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "batch_id", nullable = false, updatable = false)
    private BackfillExecutionBatchEntity batch;

    @Column(name = "batch_ref", nullable = false, length = 64, updatable = false)
    private String batchRef;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "shop_id", nullable = false, updatable = false)
    private Shop shop;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false, updatable = false)
    private Order order;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_id", nullable = false, updatable = false)
    private Payment payment;

    @Column(name = "approved_fingerprint", nullable = false, length = 128, updatable = false)
    private String approvedFingerprint;

    @Column(name = "idempotency_key", nullable = false, length = 120, updatable = false)
    private String idempotencyKey;

    @Column(name = "approved_amount", nullable = false, precision = 12, scale = 2, updatable = false)
    private BigDecimal approvedAmount;

    @Column(name = "execution_attempt", nullable = false, updatable = false)
    private Integer executionAttempt;

    @Enumerated(EnumType.STRING)
    @Column(name = "execution_status", nullable = false, length = 40, updatable = false)
    private BackfillRecordLifecycleStatus executionStatus;

    @Column(name = "revalidation_status", nullable = false, length = 30, updatable = false)
    private String revalidationStatus;

    @Column(name = "revalidation_reason", length = 500, updatable = false)
    private String revalidationReason;

    @Column(name = "execution_timestamp", nullable = false, updatable = false)
    private Instant executionTimestamp = Instant.now();

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_ledger_transaction_id", updatable = false)
    private OrderPaymentTransaction createdLedgerTransaction;

    @Column(name = "created_ledger_transaction_ref", length = 64, updatable = false)
    private String createdLedgerTransactionRef;

    @Column(name = "failure_reason", length = 500, updatable = false)
    private String failureReason;

    @Column(name = "execution_mechanism_version", nullable = false, length = 32, updatable = false)
    private String executionMechanismVersion;

    @Column(name = "audit_metadata", length = 500, updatable = false)
    private String auditMetadata;
}
