package com.cakeplatform.api.modules.salesledger;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface SalesImportBatchRepository extends JpaRepository<SalesImportBatch, Long>, JpaSpecificationExecutor<SalesImportBatch> {

    Optional<SalesImportBatch> findByIdAndShopId(Long id, Long shopId);

    Optional<SalesImportBatch> findByShopIdAndIdempotencyKey(Long shopId, String idempotencyKey);

    Page<SalesImportBatch> findByShopIdOrderByCreatedAtDescIdDesc(Long shopId, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM SalesImportBatch b WHERE b.id = :id AND b.shop.id = :shopId")
    Optional<SalesImportBatch> findByIdAndShopIdWithLock(@Param("id") Long id, @Param("shopId") Long shopId);

    @Query(value = """
            SELECT id FROM sales_import_batches
            WHERE id = :batchId
              AND shop_id = :shopId
              AND status = 'CONFIRMING'
              AND processing_token = :processingToken
              AND lease_expires_at > :now
            FOR SHARE
            """, nativeQuery = true)
    Optional<Long> findBatchIdWithShareLock(
            @Param("batchId") Long batchId,
            @Param("shopId") Long shopId,
            @Param("processingToken") String processingToken,
            @Param("now") Instant now
    );

    @Modifying
    @Query("""
            UPDATE SalesImportBatch b
            SET b.leaseExpiresAt = :newExpiry, b.updatedAt = :now
            WHERE b.id = :batchId
              AND b.shop.id = :shopId
              AND b.status = com.cakeplatform.api.modules.salesledger.SalesImportBatchStatus.CONFIRMING
              AND b.processingToken = :processingToken
            """)
    int renewLease(
            @Param("batchId") Long batchId,
            @Param("shopId") Long shopId,
            @Param("processingToken") String processingToken,
            @Param("newExpiry") Instant newExpiry,
            @Param("now") Instant now
    );

    List<SalesImportBatch> findByStatusAndLeaseExpiresAtLessThanEqual(SalesImportBatchStatus status, Instant now);
}
