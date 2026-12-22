package com.cakeplatform.api.modules.salesledger;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface ExternalOrderFulfillmentRepository
        extends JpaRepository<ExternalOrderFulfillment, Long>, JpaSpecificationExecutor<ExternalOrderFulfillment> {

    Optional<ExternalOrderFulfillment> findBySalesEntryIdAndShopId(Long salesEntryId, Long shopId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT f FROM ExternalOrderFulfillment f WHERE f.salesEntry.id = :salesEntryId AND f.shop.id = :shopId")
    Optional<ExternalOrderFulfillment> findBySalesEntryIdAndShopIdWithLock(
            @Param("salesEntryId") Long salesEntryId,
            @Param("shopId") Long shopId
    );

    Page<ExternalOrderFulfillment> findByShopIdAndPrepStatusOrderByCreatedAtDescIdDesc(
            Long shopId,
            ExternalPrepStatus prepStatus,
            Pageable pageable
    );
}
