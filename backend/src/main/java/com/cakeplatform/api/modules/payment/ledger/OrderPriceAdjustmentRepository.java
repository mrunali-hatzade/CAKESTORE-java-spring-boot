package com.cakeplatform.api.modules.payment.ledger;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface OrderPriceAdjustmentRepository extends JpaRepository<OrderPriceAdjustment, Long> {

    List<OrderPriceAdjustment> findByOrderIdAndShopIdOrderBySequenceNoAsc(Long orderId, Long shopId);

    @Query("SELECT COALESCE(MAX(a.sequenceNo), 0) FROM OrderPriceAdjustment a WHERE a.order.id = :orderId")
    int findMaxSequenceNoByOrderId(@Param("orderId") Long orderId);
}
