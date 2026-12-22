package com.cakeplatform.api.modules.subscription;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;


import java.util.List;
import java.util.Optional;

@Repository
public interface SubscriptionRepository extends JpaRepository<Subscription, Long> {
    List<Subscription> findByShopId(Long shopId);
    Optional<Subscription> findFirstByShopIdOrderByCreatedAtDesc(Long shopId);
    Optional<Subscription> findFirstByShopIdAndStatusOrderByCreatedAtDesc(Long shopId, SubscriptionStatus status);
    Optional<Subscription> findFirstByShopIdAndStatusOrderByExpiryDateDesc(Long shopId, SubscriptionStatus status);
    List<Subscription> findByShopIdAndStatusOrderByExpiryDateDesc(Long shopId, SubscriptionStatus status);
    List<Subscription> findByStatus(SubscriptionStatus status);
    org.springframework.data.domain.Page<Subscription> findByStatus(
            SubscriptionStatus status, org.springframework.data.domain.Pageable pageable);
    List<Subscription> findByShopIdAndStatusOrderByStartDateAscIdAsc(Long shopId, SubscriptionStatus status);

    @Query("SELECT s.id FROM Subscription s WHERE s.status = com.cakeplatform.api.modules.subscription.SubscriptionStatus.ACTIVE " +
           "AND s.expiryDate IS NOT NULL AND s.expiryDate <= :nowUtc AND s.id > :afterId ORDER BY s.id ASC")
    List<Long> findDueExpiredActiveIdsAfter(
            @Param("nowUtc") java.time.LocalDateTime nowUtc,
            @Param("afterId") Long afterId,
            org.springframework.data.domain.Pageable pageable);

    @Query("SELECT s.id FROM Subscription s WHERE s.status = com.cakeplatform.api.modules.subscription.SubscriptionStatus.PENDING " +
           "AND s.startDate IS NOT NULL AND s.startDate <= :nowUtc " +
           "AND (s.expiryDate IS NULL OR s.expiryDate > :nowUtc) " +
           "AND s.id > :afterId " +
           "AND s.shop.id NOT IN (SELECT a.shop.id FROM Subscription a WHERE a.status = com.cakeplatform.api.modules.subscription.SubscriptionStatus.ACTIVE " +
           "AND a.expiryDate IS NOT NULL AND a.expiryDate > :nowUtc) " +
           "ORDER BY s.id ASC")
    List<Long> findDueQueuedPendingIdsAfter(
            @Param("nowUtc") java.time.LocalDateTime nowUtc,
            @Param("afterId") Long afterId,
            org.springframework.data.domain.Pageable pageable);
    long countByStatus(SubscriptionStatus status);
    long countByStatusAndCreatedAtBetween(SubscriptionStatus status, java.time.LocalDateTime start, java.time.LocalDateTime end);
    void deleteByShopId(Long shopId);

    @Query("SELECT COUNT(DISTINCT s.shop.id) FROM Subscription s WHERE s.status = :status")
    long countUniqueShopsByStatus(@Param("status") SubscriptionStatus status);

    @Query("SELECT COUNT(DISTINCT s.shop.id) FROM Subscription s WHERE s.status = :status AND s.shop.id NOT IN (SELECT sub.shop.id FROM Subscription sub WHERE sub.status = 'ACTIVE')")
    long countUniqueShopsByStatusExcludingActive(@Param("status") SubscriptionStatus status);

    @Query("SELECT COUNT(DISTINCT s.shop.id) FROM Subscription s WHERE s.status = :status AND s.createdAt >= :startDate AND s.createdAt <= :endDate")
    long countUniqueShopsByStatusBetween(@Param("status") SubscriptionStatus status, @Param("startDate") java.time.LocalDateTime startDate, @Param("endDate") java.time.LocalDateTime endDate);

    @Query("SELECT COUNT(DISTINCT s.shop.id) FROM Subscription s WHERE s.status = :status AND s.createdAt >= :startDate AND s.createdAt <= :endDate AND s.shop.id NOT IN (SELECT sub.shop.id FROM Subscription sub WHERE sub.status = 'ACTIVE')")
    long countUniqueShopsByStatusExcludingActiveBetween(@Param("status") SubscriptionStatus status, @Param("startDate") java.time.LocalDateTime startDate, @Param("endDate") java.time.LocalDateTime endDate);

}
