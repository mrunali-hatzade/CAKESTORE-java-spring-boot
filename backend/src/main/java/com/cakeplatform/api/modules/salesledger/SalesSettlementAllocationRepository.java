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

    @Query("SELECT COALESCE(SUM(a.allocatedAmount), 0) FROM SalesSettlementAllocation a WHERE a.settlementBatch.id = :batchId")
    BigDecimal sumAllocatedByBatchId(@Param("batchId") Long batchId);

    @Query("SELECT COALESCE(SUM(a.allocatedAmount), 0) FROM SalesSettlementAllocation a WHERE a.salesEntry.id = :salesEntryId")
    BigDecimal sumAllocatedBySalesEntryId(@Param("salesEntryId") Long salesEntryId);
}
