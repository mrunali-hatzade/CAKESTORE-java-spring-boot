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
}
