package com.cakeplatform.api.modules.payment.audit.backfill;

import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.user.User;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "backfill_execution_batches")
@Getter
@Setter
@NoArgsConstructor
public class BackfillExecutionBatchEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "batch_ref", nullable = false, unique = true, length = 64, updatable = false)
    private String batchRef;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "shop_id", nullable = false, updatable = false)
    private Shop shop;

    @Column(name = "manifest_id", nullable = false, length = 100, updatable = false)
    private String manifestId;

    @Column(name = "manifest_version", nullable = false, length = 20, updatable = false)
    private String manifestVersion;

    @Column(name = "manifest_checksum", nullable = false, length = 128, updatable = false)
    private String manifestChecksum;

    @Column(name = "execution_mode", nullable = false, length = 30, updatable = false)
    private String executionMode;

    @Enumerated(EnumType.STRING)
    @Column(name = "batch_status", nullable = false, length = 35)
    private BackfillBatchStatus batchStatus = BackfillBatchStatus.CREATED;

    @Column(name = "execution_mechanism_version", nullable = false, length = 32, updatable = false)
    private String executionMechanismVersion;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "approved_by_user_id", updatable = false)
    private User approvedByUser;

    @Column(name = "approval_timestamp", updatable = false)
    private Instant approvalTimestamp;

    @Column(name = "batch_size", nullable = false, updatable = false)
    private Integer batchSize;

    @Column(name = "executed_count", nullable = false)
    private Integer executedCount = 0;

    @Column(name = "simulated_count", nullable = false)
    private Integer simulatedCount = 0;

    @Column(name = "skipped_count", nullable = false)
    private Integer skippedCount = 0;

    @Column(name = "rejected_count", nullable = false)
    private Integer rejectedCount = 0;

    @Column(name = "failed_count", nullable = false)
    private Integer failedCount = 0;

    @Column(name = "batch_result_summary", length = 500)
    private String batchResultSummary;

    @Column(name = "batch_failure_summary", length = 500)
    private String batchFailureSummary;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "completed_at")
    private Instant completedAt;
}
