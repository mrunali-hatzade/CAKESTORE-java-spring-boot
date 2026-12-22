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
@Table(name = "sales_entry_collections")
@Getter
@Setter
@NoArgsConstructor
public class SalesEntryCollection {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "shop_id", nullable = false)
    private Shop shop;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sales_entry_id", nullable = false)
    private SalesEntry salesEntry;

    @Column(name = "payment_method", nullable = false, length = 32)
    private String paymentMethod; // CASH, UPI, CARD, OTHER

    @Column(name = "collection_source", nullable = false, length = 32)
    private String collectionSource;

    @Column(name = "settlement_provider", length = 32)
    private String settlementProvider;

    @Column(name = "amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal amount = BigDecimal.ZERO;

    @Column(name = "payment_reference", length = 128)
    private String paymentReference;

    @Column(name = "collected_at", nullable = false)
    private Instant collectedAt = Instant.now();

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "recorded_by_user_id")
    private User recordedByUser;

    @Column(name = "idempotency_key", length = 128)
    private String idempotencyKey;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (this.createdAt == null) this.createdAt = now;
        if (this.collectedAt == null) this.collectedAt = now;
    }
}
