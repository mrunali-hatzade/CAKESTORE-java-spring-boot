package com.cakeplatform.api.modules.payment.ledger;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface OrderPaymentIntentRepository extends JpaRepository<OrderPaymentIntent, Long> {

    List<OrderPaymentIntent> findByOrderIdAndShopIdOrderByCreatedAtDesc(Long orderId, Long shopId);

    List<OrderPaymentIntent> findByOrderIdAndShopIdAndStatusIn(Long orderId, Long shopId, List<String> statuses);

    Optional<OrderPaymentIntent> findByGatewayProviderAndGatewayOrderId(String gatewayProvider, String gatewayOrderId);
}
