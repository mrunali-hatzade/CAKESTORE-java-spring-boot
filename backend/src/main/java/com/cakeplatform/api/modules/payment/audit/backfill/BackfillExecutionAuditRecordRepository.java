package com.cakeplatform.api.modules.payment.audit.backfill;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface BackfillExecutionAuditRecordRepository extends JpaRepository<BackfillExecutionAuditRecordEntity, Long> {

    List<BackfillExecutionAuditRecordEntity> findByBatchRefAndShopIdOrderByExecutionAttemptAscIdAsc(String batchRef, Long shopId);

    Page<BackfillExecutionAuditRecordEntity> findByShopIdOrderByExecutionTimestampDescIdDesc(Long shopId, Pageable pageable);

    Page<BackfillExecutionAuditRecordEntity> findByShopIdAndExecutionStatusOrderByExecutionTimestampDescIdDesc(
            Long shopId, BackfillRecordLifecycleStatus executionStatus, Pageable pageable);

    List<BackfillExecutionAuditRecordEntity> findByShopIdAndIdempotencyKeyOrderByExecutionTimestampAscIdAsc(
            Long shopId, String idempotencyKey);

    List<BackfillExecutionAuditRecordEntity> findByShopIdAndCreatedLedgerTransactionRefOrderByExecutionTimestampAscIdAsc(
            Long shopId, String createdLedgerTransactionRef);
}
