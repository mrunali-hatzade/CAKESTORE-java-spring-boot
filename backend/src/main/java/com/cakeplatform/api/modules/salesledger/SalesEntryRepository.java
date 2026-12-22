package com.cakeplatform.api.modules.salesledger;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface SalesEntryRepository extends JpaRepository<SalesEntry, Long> {

    Optional<SalesEntry> findByIdAndShopId(Long id, Long shopId);

    Optional<SalesEntry> findByShopIdAndSourceOrderId(Long shopId, Long sourceOrderId);

    Optional<SalesEntry> findByShopIdAndSourceChannelAndExternalReference(Long shopId, String sourceChannel, String externalReference);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM SalesEntry s WHERE s.shop.id = :shopId AND s.sourceChannel = :sourceChannel AND s.externalReference = :externalReference")
    Optional<SalesEntry> findByShopIdAndSourceChannelAndExternalReferenceWithLock(
            @Param("shopId") Long shopId,
            @Param("sourceChannel") String sourceChannel,
            @Param("externalReference") String externalReference
    );

    @Query("""
            SELECT s.externalReference FROM SalesEntry s
            WHERE s.shop.id = :shopId
              AND s.sourceChannel = :sourceChannel
              AND s.externalReference IN :externalReferences
            """)
    List<String> findExistingExternalReferences(
            @Param("shopId") Long shopId,
            @Param("sourceChannel") String sourceChannel,
            @Param("externalReferences") Collection<String> externalReferences
    );

    Optional<SalesEntry> findByShopIdAndIdempotencyKey(Long shopId, String idempotencyKey);

    Page<SalesEntry> findByShopIdOrderBySaleDateDescIdDesc(Long shopId, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM SalesEntry s WHERE s.id = :id AND s.shop.id = :shopId")
    Optional<SalesEntry> findByIdAndShopIdWithLock(@Param("id") Long id, @Param("shopId") Long shopId);

    @Query("""
            SELECT s FROM SalesEntry s
            LEFT JOIN s.sourceOrder o
            WHERE s.shop.id = :shopId
              AND (:channel IS NULL OR s.sourceChannel = :channel)
              AND (:status IS NULL OR s.status = :status)
              AND s.saleDate >= :fromDate
              AND s.saleDate <= :toDate
              AND (:search = '' OR LOWER(COALESCE(s.externalReference, '')) LIKE LOWER(CONCAT('%', :search, '%'))
                   OR LOWER(COALESCE(o.orderNumber, '')) LIKE LOWER(CONCAT('%', :search, '%')))
            """)
    Page<SalesEntry> searchByShopId(
            @Param("shopId") Long shopId,
            @Param("channel") String channel,
            @Param("status") String status,
            @Param("fromDate") Instant fromDate,
            @Param("toDate") Instant toDate,
            @Param("search") String search,
            Pageable pageable
    );

    @Query("""
            SELECT s FROM SalesEntry s
            WHERE s.shop.id = :shopId
              AND (:channel IS NULL OR s.sourceChannel = :channel)
              AND s.saleDate >= :fromDate
              AND s.saleDate <= :toDate
            """)
    List<SalesEntry> findAllForSummary(
            @Param("shopId") Long shopId,
            @Param("channel") String channel,
            @Param("fromDate") Instant fromDate,
            @Param("toDate") Instant toDate
    );

    @Query("""
            SELECT s FROM SalesEntry s
            WHERE s.shop.id = :shopId
              AND s.sourceOrder IS NULL
              AND s.sourceChannel IN ('WALK_IN', 'WHATSAPP', 'PHONE')
              AND (:channel IS NULL OR s.sourceChannel = :channel)
              AND (:status IS NULL OR s.status = :status)
              AND s.saleDate >= :fromDate
              AND s.saleDate <= :toDate
              AND (:search = '' OR LOWER(COALESCE(s.externalReference, '')) LIKE LOWER(CONCAT('%', :search, '%'))
                   OR LOWER(COALESCE(s.customerName, '')) LIKE LOWER(CONCAT('%', :search, '%'))
                   OR LOWER(COALESCE(s.customerPhone, '')) LIKE LOWER(CONCAT('%', :search, '%')))
            """)
    Page<SalesEntry> searchPosByShopId(
            @Param("shopId") Long shopId,
            @Param("channel") String channel,
            @Param("status") String status,
            @Param("fromDate") Instant fromDate,
            @Param("toDate") Instant toDate,
            @Param("search") String search,
            Pageable pageable
    );

    @Query("""
            SELECT s FROM SalesEntry s
            LEFT JOIN FETCH s.sourceOrder
            WHERE s.shop.id = :shopId
              AND s.saleDate >= :startInstant
              AND s.saleDate < :endInstant
            ORDER BY s.saleDate DESC, s.id DESC
            """)
    List<SalesEntry> findByShopIdAndSaleDateWindow(
            @Param("shopId") Long shopId,
            @Param("startInstant") Instant startInstant,
            @Param("endInstant") Instant endInstant
    );
}
