package com.cakeplatform.api.modules.salesledger;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

public interface SalesSettlementAllocationRepository extends JpaRepository<SalesSettlementAllocation, Long> {

    List<SalesSettlementAllocation> findBySalesEntryIdAndShopIdOrderByCreatedAtAscIdAsc(Long salesEntryId, Long shopId);

    List<SalesSettlementAllocation> findBySettlementBatchIdAndShopIdOrderByCreatedAtAscIdAsc(Long settlementBatchId, Long shopId);

    Optional<SalesSettlementAllocation> findBySettlementBatchIdAndSalesEntryId(Long settlementBatchId, Long salesEntryId);

    Optional<SalesSettlementAllocation> findByShopIdAndIdempotencyKey(Long shopId, String idempotencyKey);

    @Query("SELECT COALESCE(SUM(a.allocatedAmount), 0) FROM SalesSettlementAllocation a WHERE a.settlementBatch.id = :batchId")
    BigDecimal sumAllocatedByBatchId(@Param("batchId") Long batchId);

    @Query("SELECT COALESCE(SUM(a.allocatedAmount), 0) FROM SalesSettlementAllocation a WHERE a.salesEntry.id = :salesEntryId")
    BigDecimal sumAllocatedBySalesEntryId(@Param("salesEntryId") Long salesEntryId);

    @Query("SELECT COALESCE(SUM(a.allocatedAmount), 0) FROM SalesSettlementAllocation a WHERE a.salesEntry.id = :salesEntryId AND a.settlementCategory = :category")
    BigDecimal sumAllocatedBySalesEntryIdAndCategory(@Param("salesEntryId") Long salesEntryId, @Param("category") String category);

    @Query("SELECT COALESCE(SUM(a.allocatedAmount), 0) FROM SalesSettlementAllocation a WHERE a.salesEntry.id = :salesEntryId AND a.settlementCategory IS NULL")
    BigDecimal sumAllocatedBySalesEntryIdWithNullCategory(@Param("salesEntryId") Long salesEntryId);

    @Query("""
            SELECT a FROM SalesSettlementAllocation a
            JOIN a.settlementBatch b
            WHERE a.shop.id = :shopId
              AND b.shop.id = :shopId
              AND b.payoutDate >= :startInstant
              AND b.payoutDate < :endInstant
            ORDER BY b.payoutDate ASC, a.createdAt ASC, a.id ASC
            """)
    List<SalesSettlementAllocation> findAllocationsByPayoutDateWindow(
            @Param("shopId") Long shopId,
            @Param("startInstant") java.time.Instant startInstant,
            @Param("endInstant") java.time.Instant endInstant
    );

    @Query("""
            SELECT a.settlementCategory, COALESCE(SUM(a.allocatedAmount), 0)
            FROM SalesSettlementAllocation a
            JOIN a.settlementBatch b
            WHERE a.shop.id = :shopId
              AND b.shop.id = :shopId
              AND a.salesEntry.id IN :entryIds
            GROUP BY a.settlementCategory
            """)
    List<Object[]> sumAllocatedBySalesEntryIdsGroupedByCategory(
            @Param("shopId") Long shopId,
            @Param("entryIds") java.util.Collection<Long> entryIds
    );
}
