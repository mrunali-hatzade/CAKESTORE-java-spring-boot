package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.user.User;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "sales_import_batches")
@Getter
@Setter
@NoArgsConstructor
public class SalesImportBatch {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "shop_id", nullable = false)
    private Shop shop;

    @Column(name = "source_channel", nullable = false, length = 32)
    private String sourceChannel;

    @Enumerated(EnumType.STRING)
    @Column(name = "import_type", nullable = false, length = 24)
    private SalesImportType importType = SalesImportType.SALES;

    @Column(name = "file_name", nullable = false, length = 255)
    private String fileName;

    @Column(name = "file_sha256", nullable = false, length = 64)
    private String fileSha256;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private SalesImportBatchStatus status = SalesImportBatchStatus.PREVIEW;

    @Column(name = "total_rows", nullable = false)
    private Integer totalRows = 0;

    @Column(name = "preview_valid_rows", nullable = false)
    private Integer previewValidRows = 0;

    @Column(name = "preview_duplicate_rows", nullable = false)
    private Integer previewDuplicateRows = 0;

    @Column(name = "preview_invalid_rows", nullable = false)
    private Integer previewInvalidRows = 0;

    @Column(name = "imported_rows", nullable = false)
    private Integer importedRows = 0;

    @Column(name = "skipped_rows", nullable = false)
    private Integer skippedRows = 0;

    @Column(name = "failed_rows", nullable = false)
    private Integer failedRows = 0;

    @Column(name = "idempotency_key", length = 128)
    private String idempotencyKey;

    @Column(name = "processing_token", length = 64)
    private String processingToken;

    @Column(name = "lease_expires_at")
    private Instant leaseExpiresAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by_user_id", nullable = false)
    private User createdByUser;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (this.createdAt == null) this.createdAt = now;
        if (this.updatedAt == null) this.updatedAt = now;
        if (this.importType == null) this.importType = SalesImportType.SALES;
        if (this.status == null) this.status = SalesImportBatchStatus.PREVIEW;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }
}
