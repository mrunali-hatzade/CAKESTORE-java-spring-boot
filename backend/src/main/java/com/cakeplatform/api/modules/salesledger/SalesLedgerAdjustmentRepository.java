package com.cakeplatform.api.modules.salesledger;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface SalesLedgerAdjustmentRepository extends JpaRepository<SalesLedgerAdjustment, Long> {

    List<SalesLedgerAdjustment> findBySalesEntryIdAndShopIdOrderByCreatedAtAscIdAsc(Long salesEntryId, Long shopId);

    Optional<SalesLedgerAdjustment> findByShopIdAndIdempotencyKey(Long shopId, String idempotencyKey);

    @Query("""
            SELECT a.externalRefundReference FROM SalesLedgerAdjustment a
            WHERE a.shop.id = :shopId
              AND a.externalRefundReference IN :externalRefundReferences
            """)
    List<String> findExistingExternalRefundReferences(
            @Param("shopId") Long shopId,
            @Param("externalRefundReferences") Collection<String> externalRefundReferences
    );
}
