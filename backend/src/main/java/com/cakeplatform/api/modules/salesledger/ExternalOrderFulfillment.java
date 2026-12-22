package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.user.User;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "external_order_fulfillments")
@Getter
@Setter
@NoArgsConstructor
public class ExternalOrderFulfillment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "shop_id", nullable = false)
    private Shop shop;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sales_entry_id", nullable = false, unique = true)
    private SalesEntry salesEntry;

    @Enumerated(EnumType.STRING)
    @Column(name = "prep_status", nullable = false, length = 24)
    private ExternalPrepStatus prepStatus = ExternalPrepStatus.NEW;

    @Column(name = "external_platform_status", length = 64)
    private String externalPlatformStatus;

    @Column(name = "fulfillment_type", length = 32)
    private String fulfillmentType;

    @Column(name = "notes", length = 500)
    private String notes;

    @Column(name = "accepted_at")
    private Instant acceptedAt;

    @Column(name = "preparing_at")
    private Instant preparingAt;

    @Column(name = "ready_at")
    private Instant readyAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "updated_by_user_id")
    private User updatedByUser;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (this.createdAt == null) this.createdAt = now;
        if (this.updatedAt == null) this.updatedAt = now;
        if (this.prepStatus == null) this.prepStatus = ExternalPrepStatus.NEW;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }
}
