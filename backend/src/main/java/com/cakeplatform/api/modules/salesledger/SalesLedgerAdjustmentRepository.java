package com.cakeplatform.api.modules.salesledger;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SalesLedgerAdjustmentRepository extends JpaRepository<SalesLedgerAdjustment, Long> {

    List<SalesLedgerAdjustment> findBySalesEntryIdAndShopIdOrderByCreatedAtAscIdAsc(Long salesEntryId, Long shopId);

    Optional<SalesLedgerAdjustment> findByShopIdAndIdempotencyKey(Long shopId, String idempotencyKey);
}
