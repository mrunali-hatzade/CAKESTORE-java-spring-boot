package com.cakeplatform.api.modules.payment.ledger;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface OrderPaymentReconciliationRepository extends JpaRepository<OrderPaymentReconciliation, Long> {

    Optional<OrderPaymentReconciliation> findByTransactionId(Long transactionId);

    List<OrderPaymentReconciliation> findByOrderIdAndShopId(Long orderId, Long shopId);

    boolean existsByOrderIdAndShopIdAndStatus(Long orderId, Long shopId, String status);
}
