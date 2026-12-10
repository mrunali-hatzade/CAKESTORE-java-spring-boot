package com.cakeplatform.api.modules.salesledger;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface SalesSettlementBatchRepository extends JpaRepository<SalesSettlementBatch, Long> {

    Optional<SalesSettlementBatch> findByIdAndShopId(Long id, Long shopId);

    Page<SalesSettlementBatch> findByShopIdOrderByPayoutDateDescIdDesc(Long shopId, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM SalesSettlementBatch b WHERE b.id = :id AND b.shop.id = :shopId")
    Optional<SalesSettlementBatch> findByIdAndShopIdWithLock(@Param("id") Long id, @Param("shopId") Long shopId);
}
