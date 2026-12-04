package com.cakeplatform.api.modules.payment.ledger;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface OrderRefundRequestRepository extends JpaRepository<OrderRefundRequest, Long> {

    List<OrderRefundRequest> findByOrderIdAndShopIdOrderByCreatedAtAscIdAsc(Long orderId, Long shopId);

    List<OrderRefundRequest> findByOriginalCollectionIdAndStatusIn(Long originalCollectionId, List<String> statuses);

    List<OrderRefundRequest> findByOrderIdAndShopIdAndStatusIn(Long orderId, Long shopId, List<String> statuses);

    Optional<OrderRefundRequest> findByIdempotencyKey(String idempotencyKey);

    Optional<OrderRefundRequest> findByGatewayRefundId(String gatewayRefundId);

    List<OrderRefundRequest> findByShopIdOrderByCreatedAtDescIdDesc(Long shopId);

    List<OrderRefundRequest> findByStatusIn(List<String> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM OrderRefundRequest r WHERE r.id = :id AND r.shop.id = :shopId")
    Optional<OrderRefundRequest> findByIdAndShopIdWithLock(@Param("id") Long id, @Param("shopId") Long shopId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM OrderRefundRequest r WHERE r.gatewayRefundId = :gatewayRefundId")
    Optional<OrderRefundRequest> findByGatewayRefundIdWithLock(@Param("gatewayRefundId") String gatewayRefundId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM OrderRefundRequest r WHERE r.id = :id AND r.order.id = :orderId AND r.shop.id = :shopId")
    Optional<OrderRefundRequest> findByIdAndOrderIdAndShopIdWithLock(
            @Param("id") Long id,
            @Param("orderId") Long orderId,
            @Param("shopId") Long shopId
    );
}
