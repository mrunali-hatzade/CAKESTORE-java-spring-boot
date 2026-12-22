package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.user.User;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "sales_settlement_batches")
@Getter
@Setter
@NoArgsConstructor
public class SalesSettlementBatch {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "shop_id", nullable = false)
    private Shop shop;

    @Column(name = "source_channel", nullable = false, length = 32)
    private String sourceChannel;

    @Column(name = "settlement_category", length = 32)
    private String settlementCategory;

    @Column(name = "payout_reference", length = 128)
    private String payoutReference;

    @Column(name = "payout_date", nullable = false)
    private Instant payoutDate = Instant.now();

    @Column(name = "gross_payout_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal grossPayoutAmount = BigDecimal.ZERO;

    @Column(name = "platform_fee_deducted", nullable = false, precision = 12, scale = 2)
    private BigDecimal platformFeeDeducted = BigDecimal.ZERO;

    @Column(name = "gateway_fee_deducted", nullable = false, precision = 12, scale = 2)
    private BigDecimal gatewayFeeDeducted = BigDecimal.ZERO;

    @Column(name = "net_payout_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal netPayoutAmount = BigDecimal.ZERO;

    @Column(name = "discrepancy_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal discrepancyAmount = BigDecimal.ZERO;

    @Column(name = "reconciliation_status", nullable = false, length = 32)
    private String reconciliationStatus = "PENDING"; // PENDING, MATCHED, DISCREPANCY

    @Column(name = "notes", length = 500)
    private String notes;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by_user_id")
    private User createdByUser;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (this.createdAt == null) this.createdAt = now;
        if (this.payoutDate == null) this.payoutDate = now;
    }
}
