package com.cakeplatform.api.modules.salesledger;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SalesEntryCollectionRepository extends JpaRepository<SalesEntryCollection, Long> {
    List<SalesEntryCollection> findBySalesEntryIdAndShopIdOrderByCollectedAtAscIdAsc(Long salesEntryId, Long shopId);

    Optional<SalesEntryCollection> findByShopIdAndIdempotencyKey(Long shopId, String idempotencyKey);
}
