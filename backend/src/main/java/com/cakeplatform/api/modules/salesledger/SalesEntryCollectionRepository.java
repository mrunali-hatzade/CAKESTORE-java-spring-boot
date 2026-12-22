package com.cakeplatform.api.modules.salesledger;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface SalesEntryCollectionRepository extends JpaRepository<SalesEntryCollection, Long> {
    List<SalesEntryCollection> findBySalesEntryIdAndShopIdOrderByCollectedAtAscIdAsc(Long salesEntryId, Long shopId);

    Optional<SalesEntryCollection> findByShopIdAndIdempotencyKey(Long shopId, String idempotencyKey);

    @Query("""
            SELECT c FROM SalesEntryCollection c
            JOIN c.salesEntry se
            WHERE c.shop.id = :shopId
              AND se.shop.id = :shopId
              AND se.sourceOrder IS NULL
              AND c.collectedAt >= :startInstant
              AND c.collectedAt < :endInstant
            ORDER BY c.collectedAt ASC, c.id ASC
            """)
    List<SalesEntryCollection> findPosAndExternalCollectionsInWindow(
            @Param("shopId") Long shopId,
            @Param("startInstant") Instant startInstant,
            @Param("endInstant") Instant endInstant
    );
}
