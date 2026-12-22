package com.cakeplatform.api.modules.payment.ledger;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

@Repository
public interface OrderPaymentTransactionRepository extends JpaRepository<OrderPaymentTransaction, Long> {

    List<OrderPaymentTransaction> findByOrderIdAndShopIdOrderByEffectiveAtAscIdAsc(Long orderId, Long shopId);

    List<OrderPaymentTransaction> findByOrderIdInAndShopIdOrderByEffectiveAtAscIdAsc(List<Long> orderIds, Long shopId);

    Optional<OrderPaymentTransaction> findByIdempotencyKey(String idempotencyKey);

    Optional<OrderPaymentTransaction> findByGatewayProviderAndGatewayPaymentIdAndEntryType(
            String gatewayProvider, String gatewayPaymentId, String entryType);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM OrderPaymentTransaction t WHERE t.id = :id AND t.order.id = :orderId AND t.shop.id = :shopId")
    Optional<OrderPaymentTransaction> findByIdAndOrderIdAndShopIdWithLock(
            @Param("id") Long id,
            @Param("orderId") Long orderId,
            @Param("shopId") Long shopId
    );

    @Query("SELECT t FROM OrderPaymentTransaction t WHERE t.id = :id AND t.order.id = :orderId AND t.shop.id = :shopId")
    Optional<OrderPaymentTransaction> findByIdAndOrderIdAndShopId(
            @Param("id") Long id,
            @Param("orderId") Long orderId,
            @Param("shopId") Long shopId
    );

    @Query("SELECT COALESCE(SUM(t.amount), 0) FROM OrderPaymentTransaction t " +
           "WHERE t.order.id = :orderId AND t.shop.id = :shopId AND t.entryType = :entryType")
    BigDecimal sumAmountByOrderIdAndShopIdAndEntryType(
            @Param("orderId") Long orderId,
            @Param("shopId") Long shopId,
            @Param("entryType") String entryType
    );

    @Query("SELECT COALESCE(SUM(t.amount), 0) FROM OrderPaymentTransaction t " +
           "WHERE t.originalCollectionId = :collectionId AND t.entryType IN ('REFUND', 'CORRECTION_REVERSAL')")
    BigDecimal sumConsumedSettledByOriginalCollectionId(@Param("collectionId") Long collectionId);

    @Query("SELECT COALESCE(SUM(t.amount), 0) FROM OrderPaymentTransaction t " +
           "WHERE t.refundRequestId = :refundRequestId AND t.entryType = 'REFUND'")
    BigDecimal sumSettledByRefundRequestId(@Param("refundRequestId") Long refundRequestId);

    // =========================================================================
    // Phase 2.10.8N: Shop-Level Ledger Analytics Queries
    // =========================================================================

    @Query("SELECT COALESCE(SUM(t.amount), 0) FROM OrderPaymentTransaction t " +
           "WHERE t.shop.id = :shopId AND t.entryType = :entryType")
    BigDecimal sumAmountByShopIdAndEntryType(
            @Param("shopId") Long shopId,
            @Param("entryType") String entryType
    );

    @Query("SELECT COALESCE(SUM(t.amount), 0) FROM OrderPaymentTransaction t " +
           "WHERE t.shop.id = :shopId AND t.entryType = :entryType " +
           "AND t.effectiveAt >= :start AND t.effectiveAt < :end")
    BigDecimal sumAmountByShopIdAndEntryTypeBetween(
            @Param("shopId") Long shopId,
            @Param("entryType") String entryType,
            @Param("start") java.time.Instant start,
            @Param("end") java.time.Instant end
    );

    @Query("SELECT COALESCE(SUM(t.amount), 0), COUNT(t) FROM OrderPaymentTransaction t " +
           "WHERE t.shop.id = :shopId AND t.entryType = 'COLLECTION' AND t.paymentMethod = :paymentMethod")
    List<Object[]> sumCollectedByShopIdAndPaymentMethod(
            @Param("shopId") Long shopId,
            @Param("paymentMethod") String paymentMethod
    );

    @Query("SELECT COALESCE(SUM(t.amount), 0), COUNT(t) FROM OrderPaymentTransaction t " +
           "WHERE t.shop.id = :shopId AND t.entryType = 'COLLECTION' AND t.paymentMethod IN :paymentMethods")
    List<Object[]> sumCollectedByShopIdAndPaymentMethodsIn(
            @Param("shopId") Long shopId,
            @Param("paymentMethods") java.util.Collection<String> paymentMethods
    );

    @Query("SELECT t.paymentMethod, COUNT(t), COALESCE(SUM(t.amount), 0) FROM OrderPaymentTransaction t " +
           "WHERE t.shop.id = :shopId AND t.entryType = 'COLLECTION' " +
           "GROUP BY t.paymentMethod")
    List<Object[]> sumCollectionsGroupedByPaymentMethod(@Param("shopId") Long shopId);

    @Query("SELECT t FROM OrderPaymentTransaction t " +
           "WHERE t.shop.id = :shopId AND t.entryType = 'COLLECTION' " +
           "AND t.effectiveAt >= :start " +
           "ORDER BY t.effectiveAt ASC")
    List<OrderPaymentTransaction> findRecentCollectionsByShopId(
            @Param("shopId") Long shopId,
            @Param("start") java.time.Instant start
    );

    // =========================================================================
    // Phase 2.10.8N: Platform-Level Ledger Analytics Queries (Cross-Shop / Super Admin)
    // =========================================================================

    @Query("SELECT COALESCE(SUM(t.amount), 0) FROM OrderPaymentTransaction t " +
           "WHERE t.entryType = :entryType")
    BigDecimal sumTotalPlatformAmountByEntryType(@Param("entryType") String entryType);

    @Query("SELECT COALESCE(SUM(t.amount), 0) FROM OrderPaymentTransaction t " +
           "WHERE t.entryType = :entryType " +
           "AND t.effectiveAt >= :start AND t.effectiveAt < :end")
    BigDecimal sumPlatformAmountByEntryTypeBetween(
            @Param("entryType") String entryType,
            @Param("start") java.time.Instant start,
            @Param("end") java.time.Instant end
    );

    @Query("SELECT t FROM OrderPaymentTransaction t " +
           "WHERE t.shop.id = :shopId " +
           "AND t.entryType IN :entryTypes " +
           "AND t.effectiveAt >= :start AND t.effectiveAt < :end " +
           "ORDER BY t.effectiveAt ASC, t.id ASC")
    List<OrderPaymentTransaction> findByShopIdAndEntryTypeInAndEffectiveAtRange(
            @Param("shopId") Long shopId,
            @Param("entryTypes") java.util.Collection<String> entryTypes,
            @Param("start") java.time.Instant start,
            @Param("end") java.time.Instant end
    );

    List<OrderPaymentTransaction> findByIdInAndShopId(
            java.util.Collection<Long> ids,
            Long shopId
    );
}
