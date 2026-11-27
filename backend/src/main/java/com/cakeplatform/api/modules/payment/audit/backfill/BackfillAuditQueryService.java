package com.cakeplatform.api.modules.payment.audit.backfill;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * Internal, strictly read-only audit reporting service for Slice 2C-4.
 * Not exposed via any REST controller; contains zero customer PII.
 */
@Service
@RequiredArgsConstructor
public class BackfillAuditQueryService {

    private final BackfillExecutionBatchRepository batchRepository;
    private final BackfillExecutionAuditRecordRepository auditRecordRepository;

    @Transactional(readOnly = true)
    public Optional<BackfillExecutionBatchEntity> findBatch(String batchRef, Long shopId) {
        return batchRepository.findByBatchRefAndShopId(batchRef, shopId);
    }

    @Transactional(readOnly = true)
    public Page<BackfillExecutionBatchEntity> listBatchesForShop(Long shopId, int page, int size) {
        return batchRepository.findByShopIdOrderByCreatedAtDesc(
                shopId, PageRequest.of(Math.max(page, 0), clampSize(size)));
    }

    @Transactional(readOnly = true)
    public List<BackfillExecutionAuditRecordEntity> findRecordsByBatch(String batchRef, Long shopId) {
        return auditRecordRepository.findByBatchRefAndShopIdOrderByExecutionAttemptAscIdAsc(batchRef, shopId);
    }

    @Transactional(readOnly = true)
    public Page<BackfillExecutionAuditRecordEntity> findRecordsForShop(
            Long shopId, BackfillRecordLifecycleStatus status, int page, int size) {
        PageRequest pageable = PageRequest.of(Math.max(page, 0), clampSize(size));
        if (status != null) {
            return auditRecordRepository.findByShopIdAndExecutionStatusOrderByExecutionTimestampDescIdDesc(
                    shopId, status, pageable);
        }
        return auditRecordRepository.findByShopIdOrderByExecutionTimestampDescIdDesc(shopId, pageable);
    }

    @Transactional(readOnly = true)
    public List<BackfillExecutionAuditRecordEntity> findByIdempotencyKey(Long shopId, String idempotencyKey) {
        return auditRecordRepository.findByShopIdAndIdempotencyKeyOrderByExecutionTimestampAscIdAsc(shopId, idempotencyKey);
    }

    @Transactional(readOnly = true)
    public List<BackfillExecutionAuditRecordEntity> findByLedgerTransactionRef(Long shopId, String transactionRef) {
        return auditRecordRepository.findByShopIdAndCreatedLedgerTransactionRefOrderByExecutionTimestampAscIdAsc(
                shopId, transactionRef);
    }

    private int clampSize(int size) {
        return Math.min(Math.max(size, 1), 100);
    }
}
