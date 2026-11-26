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
 * Append-only sequential commercial order price adjustment entry.
 * Protected against UPDATE and DELETE at the PostgreSQL trigger level (fn_ledger_immutable).
 */
@Entity
@Table(name = "order_price_adjustments")
@Getter
@Setter
@NoArgsConstructor
public class OrderPriceAdjustment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false, updatable = false)
    private Order order;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "shop_id", nullable = false, updatable = false)
    private Shop shop;

    @Column(name = "sequence_no", nullable = false, updatable = false)
    private Integer sequenceNo;

    @Column(name = "adjustment_type", nullable = false, length = 35, updatable = false)
    private String adjustmentType;

    @Column(name = "previous_payable", nullable = false, precision = 12, scale = 2, updatable = false)
    private BigDecimal previousPayable;

    @Column(name = "adjusted_payable", nullable = false, precision = 12, scale = 2, updatable = false)
    private BigDecimal adjustedPayable;

    @Column(name = "net_change", nullable = false, precision = 12, scale = 2, updatable = false)
    private BigDecimal netChange;

    @Column(nullable = false, length = 255, updatable = false)
    private String reason;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "approved_by_user_id", nullable = false, updatable = false)
    private User approvedByUser;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
