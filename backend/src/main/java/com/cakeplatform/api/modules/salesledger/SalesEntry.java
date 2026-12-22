package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.user.User;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "sales_entries")
@Getter
@Setter
@NoArgsConstructor
public class SalesEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "shop_id", nullable = false)
    private Shop shop;

    @Column(name = "source_channel", nullable = false, length = 32)
    private String sourceChannel;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "source_order_id")
    private Order sourceOrder;

    @Column(name = "external_reference", length = 128)
    private String externalReference;

    @Column(name = "idempotency_key", length = 128)
    private String idempotencyKey;

    @Column(name = "sale_date", nullable = false)
    private Instant saleDate = Instant.now();

    @Column(name = "status", nullable = false, length = 32)
    private String status = "RECORDED";

    @Column(name = "gross_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal grossAmount = BigDecimal.ZERO;

    @Column(name = "discount_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal discountAmount = BigDecimal.ZERO;

    /**
     * Nullable by design (Safeguard 3): unknown historical tax remains NULL rather than fabricated as 0.00.
     */
    @Column(name = "tax_amount", precision = 12, scale = 2)
    private BigDecimal taxAmount;

    @Column(name = "delivery_charge", nullable = false, precision = 12, scale = 2)
    private BigDecimal deliveryCharge = BigDecimal.ZERO;

    @Column(name = "refund_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal refundAmount = BigDecimal.ZERO;

    @Column(name = "platform_fee_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal platformFeeAmount = BigDecimal.ZERO;

    @Column(name = "gateway_fee_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal gatewayFeeAmount = BigDecimal.ZERO;

    @Column(name = "net_revenue", nullable = false, precision = 12, scale = 2)
    private BigDecimal netRevenue = BigDecimal.ZERO;

    @Column(name = "collected_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal collectedAmount = BigDecimal.ZERO;

    @Column(name = "expected_settlement_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal expectedSettlementAmount = BigDecimal.ZERO;

    @Column(name = "actual_settlement_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal actualSettlementAmount = BigDecimal.ZERO;

    @Column(name = "bakery_direct_collected", nullable = false, precision = 12, scale = 2)
    private BigDecimal bakeryDirectCollected = BigDecimal.ZERO;

    @Column(name = "aggregator_collected", nullable = false, precision = 12, scale = 2)
    private BigDecimal aggregatorCollected = BigDecimal.ZERO;

    @Column(name = "card_acquirer_collected", nullable = false, precision = 12, scale = 2)
    private BigDecimal cardAcquirerCollected = BigDecimal.ZERO;

    @Column(name = "expected_aggregator_settlement", nullable = false, precision = 12, scale = 2)
    private BigDecimal expectedAggregatorSettlement = BigDecimal.ZERO;

    @Column(name = "expected_card_acquirer_settlement", nullable = false, precision = 12, scale = 2)
    private BigDecimal expectedCardAcquirerSettlement = BigDecimal.ZERO;

    @Column(name = "aggregator_platform_fee_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal aggregatorPlatformFeeAmount = BigDecimal.ZERO;

    @Column(name = "aggregator_gateway_fee_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal aggregatorGatewayFeeAmount = BigDecimal.ZERO;

    @Column(name = "card_acquirer_fee_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal cardAcquirerFeeAmount = BigDecimal.ZERO;

    @Column(name = "fee_attribution_status", nullable = false, length = 32)
    private String feeAttributionStatus = "EXPLICIT";

    @Column(name = "currency", nullable = false, length = 10)
    private String currency = "INR";

    @Column(name = "import_batch_id")
    private Long importBatchId;

    @Column(name = "imported_at")
    private Instant importedAt;

    @Column(name = "customer_name", length = 120)
    private String customerName;

    @Column(name = "customer_phone", length = 32)
    private String customerPhone;

    @Column(name = "entry_mode", length = 32)
    private String entryMode;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by_user_id")
    private User createdByUser;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (this.createdAt == null) this.createdAt = now;
        if (this.updatedAt == null) this.updatedAt = now;
        if (this.saleDate == null) this.saleDate = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }
}
