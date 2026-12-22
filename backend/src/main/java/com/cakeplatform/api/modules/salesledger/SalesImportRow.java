package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.modules.shop.Shop;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "sales_import_rows")
@Getter
@Setter
@NoArgsConstructor
public class SalesImportRow {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "batch_id", nullable = false)
    private SalesImportBatch batch;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "shop_id", nullable = false)
    private Shop shop;

    @Column(name = "row_number", nullable = false)
    private Integer rowNumber;

    @Column(name = "external_reference", length = 128)
    private String externalReference;

    @Enumerated(EnumType.STRING)
    @Column(name = "validation_status", nullable = false, length = 32)
    private SalesImportRowStatus validationStatus;

    @Column(name = "error_message", length = 500)
    private String errorMessage;

    @Column(name = "parsed_payload_json", columnDefinition = "TEXT")
    private String parsedPayloadJson;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "sales_entry_id")
    private SalesEntry salesEntry;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "adjustment_id")
    private SalesLedgerAdjustment adjustment;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @PrePersist
    void onCreate() {
        if (this.createdAt == null) this.createdAt = Instant.now();
    }
}
