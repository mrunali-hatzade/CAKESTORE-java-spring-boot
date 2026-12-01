package com.cakeplatform.api.modules.order.service;

import com.cakeplatform.api.modules.audit.ActivityLoggerService;
import com.cakeplatform.api.modules.interaction.CustomCakeRequest;
import com.cakeplatform.api.modules.interaction.CustomCakeRequestRepository;
import com.cakeplatform.api.modules.notification.EmailService;
import com.cakeplatform.api.modules.notification.SmsService;
import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.shop.Shop;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class OrderService {

    private final OrderRepository orderRepository;
    private final com.cakeplatform.api.modules.security.ShopAccessValidator shopAccessValidator;
    private final ActivityLoggerService activityLogger;
    private final EmailService emailService;
    private final SmsService smsService;
    private final CustomCakeRequestRepository customCakeRequestRepository;
    private final com.cakeplatform.api.modules.payment.ledger.OrderPaymentLedgerService ledgerService;
    private final com.cakeplatform.api.modules.user.UserRepository userRepository;

    private Shop getShopForOrderArchive(Long ownerId) {
        return shopAccessValidator.validateOrderArchiveAccess(ownerId);
    }

    private Shop getShopForOrderFulfillment(Long ownerId) {
        return shopAccessValidator.validateOrderFulfillmentAccess(ownerId);
    }

    public org.springframework.data.domain.Page<Order> getPaginatedOrdersByUserId(
            Long userId, 
            String status, 
            String paymentStatus, 
            String query, 
            org.springframework.data.domain.Pageable pageable) {
        Shop shop = getShopForOrderArchive(userId);
        return orderRepository.findFilteredOrdersByShopId(shop.getId(), status, paymentStatus, query, pageable);
    }

    public List<Order> getOrdersByUserId(Long userId) {
        Shop shop = getShopForOrderArchive(userId);
        return orderRepository.findVisibleOrdersByShopId(shop.getId());
    }

    public Order getOrderDetails(Long userId, Long orderId) {
        Shop shop = getShopForOrderArchive(userId);
        return orderRepository.findByIdAndShopId(orderId, shop.getId())
                .orElseThrow(() -> new RuntimeException("Order not found or unauthorized"));
    }

    private static final java.util.Map<String, java.util.List<String>> ALLOWED_TRANSITIONS = java.util.Map.of(
        "PAYMENT_PENDING", java.util.List.of("NEW", "CONFIRMED", "CANCELLED"),
        "NEW", java.util.List.of("CONFIRMED", "PREPARING", "READY", "DELIVERED", "COMPLETED", "CANCELLED"),
        "CONFIRMED", java.util.List.of("NEW", "PREPARING", "READY", "DELIVERED", "COMPLETED", "CANCELLED"),
        "PREPARING", java.util.List.of("CONFIRMED", "READY", "DELIVERED", "COMPLETED", "CANCELLED"),
        "READY", java.util.List.of("PREPARING", "DELIVERED", "COMPLETED", "CANCELLED"),
        "DELIVERED", java.util.List.of("READY", "COMPLETED", "CANCELLED")
    );

    @Transactional
    public Order updateOrderStatus(Long userId, Long orderId, String newStatusRaw) {
        String newStatus = newStatusRaw != null ? newStatusRaw.trim().toUpperCase() : "";
        Shop shop = getShopForOrderFulfillment(userId);
        Order order = orderRepository.findByIdAndShopId(orderId, shop.getId())
                .orElseThrow(() -> new RuntimeException("Order not found or unauthorized"));

        String currentStatus = order.getOrderStatus() != null ? order.getOrderStatus().toUpperCase() : "NEW";

        if ("COMPLETED".equals(currentStatus) || "CANCELLED".equals(currentStatus)) {
            throw new IllegalStateException("Order is in a terminal state and cannot be modified.");
        }

        if (currentStatus.equals(newStatus)) {
            return order;
        }

        java.util.List<String> allowed = ALLOWED_TRANSITIONS.getOrDefault(currentStatus, java.util.List.of());
        if (!allowed.contains(newStatus)) {
            throw new IllegalArgumentException("Invalid status transition from " + currentStatus + " to " + newStatus);
        }

        order.setOrderStatus(newStatus);
        Order updated = orderRepository.save(order);
        
        if ("CANCELLED".equals(newStatus)) {
            syncCancelledCustomCake(updated);
        }

        activityLogger.logActivity(userId, shop.getId(), "ORDER_STATUS_CHANGED", "ORDER", updated.getId(), "Status: " + newStatus);

        // Register post-commit notification to avoid rolling back transaction on failures
        final Shop finalShop = shop;
        final Order finalUpdated = updated;
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronizationAdapter() {
                @Override
                public void afterCommit() {
                    notifyCustomer(finalShop, finalUpdated);
                }
            });
        } else {
            notifyCustomer(finalShop, finalUpdated);
        }
        return updated;
    }

    private void syncCancelledCustomCake(Order order) {
        customCakeRequestRepository.findByConvertedOrderId(order.getId()).ifPresent(cakeReq -> {
            if (cakeReq.getShop().getId().equals(order.getShop().getId())) {
                cakeReq.setConvertedOrderId(null);
                cakeReq.setConvertedOrderNumber(null);
                cakeReq.setStatus("REVIEWED");
                customCakeRequestRepository.save(cakeReq);
                log.info("Synchronized cancelled Order {} by resetting CustomCakeRequest {} to REVIEWED.", order.getId(), cakeReq.getId());
            } else {
                log.warn("Tenant mismatch during custom cake sync: CakeRequest {} belongs to shop {}, but Order {} belongs to shop {}",
                        cakeReq.getId(), cakeReq.getShop().getId(), order.getId(), order.getShop().getId());
            }
        });
    }

    private void notifyCustomer(Shop shop, Order order) {
        try {
            String shopName = shop.getBusinessName() != null ? shop.getBusinessName() : "CakeStore Bakery";
            String subject = String.format("Order Update: Your order #%s is now %s", order.getOrderNumber(), order.getOrderStatus());
            String body = String.format("Hello %s,\n\nYour order #%s at %s has been updated. The current status is now: %s.\n\nThank you for choosing us!",
                    order.getCustomerName() != null ? order.getCustomerName() : "Customer",
                    order.getOrderNumber(),
                    shopName,
                    order.getOrderStatus()
            );

            if (order.getCustomerEmail() != null && !order.getCustomerEmail().isBlank()) {
                emailService.sendEmail(order.getCustomerEmail(), subject, body);
            }

            if (order.getCustomerPhone() != null && !order.getCustomerPhone().isBlank()) {
                String smsBody = String.format("Update from %s: Your order #%s is now %s.", shopName, order.getOrderNumber(), order.getOrderStatus());
                smsService.sendSms(order.getCustomerPhone(), smsBody);
            }
        } catch (Exception e) {
            // Failsafe to ensure notification exceptions NEVER roll back the transaction
        }
    }

    @Transactional
    public Order updatePaymentStatus(Long userId, Long orderId, String newPaymentStatusRaw, String paymentNote) {
        String newStatus = newPaymentStatusRaw != null ? newPaymentStatusRaw.trim().toUpperCase() : "PAID";
        Shop shop = getShopForOrderFulfillment(userId);
        Order order = orderRepository.findByIdAndShopIdWithLock(orderId, shop.getId())
                .orElseThrow(() -> new RuntimeException("Order not found or unauthorized"));

        String currentPaymentStatus = order.getPaymentStatus() != null ? order.getPaymentStatus().toUpperCase() : "PENDING";
        
        // 1. Terminal cancellation guard
        if ("CANCELLED".equalsIgnoreCase(order.getOrderStatus())) {
            throw new IllegalStateException("Cannot record payment collection on a cancelled order.");
        }

        // 2. Already REFUNDED check
        if ("REFUNDED".equals(currentPaymentStatus)) {
            throw new IllegalStateException("Order is already REFUNDED and cannot be changed.");
        }

        // 3. Reject manual refund status mutation (refunds strictly reserved for financial refund workflow)
        if ("REFUNDED".equalsIgnoreCase(newStatus)) {
            throw new IllegalArgumentException("Manual refund status mutation is not permitted. Refunds must be processed through the financial refund workflow.");
        }

        // 4. Reject reverting completed payments to PENDING
        if ("PENDING".equalsIgnoreCase(newStatus)) {
            throw new IllegalArgumentException("Completed or recorded payment collections cannot be reverted to PENDING.");
        }

        // 5. Only PAID is supported for manual collection
        if (!"PAID".equalsIgnoreCase(newStatus)) {
            throw new IllegalArgumentException("Unsupported payment status update: " + newStatus);
        }

        // 6. Online gateway order guard - cannot be manually settled by owner
        String method = order.getPaymentMethod() != null ? order.getPaymentMethod().toUpperCase() : "";
        if ("ONLINE_PAYMENT".equals(method) || "RAZORPAY".equals(method)) {
            throw new IllegalArgumentException("Online gateway orders cannot be manually marked as PAID. Payments must be verified through the online gateway.");
        }

        // 7. Idempotent return if already settled
        if ("PAID".equalsIgnoreCase(currentPaymentStatus) && "SETTLED".equalsIgnoreCase(order.getFinancialStatus())) {
            log.info("Order {} is already PAID and SETTLED. Returning existing state idempotently.", order.getId());
            return order;
        }

        // 8. Record manual collection in immutable ledger
        com.cakeplatform.api.modules.user.User recordedByUser = userRepository != null 
                ? userRepository.findById(userId).orElse(null) 
                : null;

        java.math.BigDecimal amountToCollect = order.getTotalAmount() != null 
                ? order.getTotalAmount().setScale(2, java.math.RoundingMode.HALF_UP) 
                : java.math.BigDecimal.ZERO;
        if (amountToCollect.compareTo(java.math.BigDecimal.ZERO) <= 0) {
            throw new IllegalStateException("Order total amount must be greater than zero to record payment collection.");
        }

        // Check remaining outstanding balance from ledger
        var summary = ledgerService.computeSummaryInternal(order);
        if (summary.getOutstandingBalance().compareTo(java.math.BigDecimal.ZERO) > 0) {
            amountToCollect = summary.getOutstandingBalance();
        } else if ("SETTLED".equalsIgnoreCase(summary.getFinancialStatus())) {
            // Already fully collected in ledger, synchronize order fields
            order.setPaymentStatus("PAID");
            if (order.getPaidAt() == null) {
                order.setPaidAt(java.time.LocalDateTime.now());
            }
            order.setFinancialStatus("SETTLED");
            return orderRepository.save(order);
        }

        String idempotencyKey = "MANUAL_COLLECTION_ORDER_" + order.getId();
        String note = (paymentNote != null && !paymentNote.isBlank()) ? paymentNote.trim() : "COD payment collected by owner";
        String manualMethod = ("COD".equalsIgnoreCase(method) || "CASH_ON_DELIVERY".equalsIgnoreCase(method) || method.isBlank()) ? "CASH" : method;

        var tx = ledgerService.recordManualCollection(
                shop.getId(),
                order.getId(),
                amountToCollect,
                manualMethod,
                "FULL_OR_BALANCE",
                paymentNote != null && !paymentNote.isBlank() ? paymentNote.trim() : null,
                idempotencyKey,
                recordedByUser,
                java.time.Instant.now(),
                note
        );

        order.setPaymentStatus("PAID");
        order.setPaidAt(java.time.LocalDateTime.now());
        order.setTransactionId(tx.getTransactionRef());
        order.setFinancialStatus("SETTLED");

        Order updated = orderRepository.save(order);

        activityLogger.logActivity(userId, shop.getId(), "ORDER_PAYMENT_STATUS_CHANGED", "ORDER", updated.getId(),
                "Payment Status: PAID (" + tx.getTransactionRef() + ")" + (paymentNote != null ? " - " + paymentNote : ""));

        // Register email notifications to be sent after transaction commit
        final Order finalUpdated = updated;
        final Shop finalShop = shop;
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronizationAdapter() {
                @Override
                public void afterCommit() {
                    notifyCustomerPaymentReceived(finalShop, finalUpdated);
                }
            });
        } else {
            notifyCustomerPaymentReceived(finalShop, finalUpdated);
        }

        return updated;
    }

    private void notifyCustomerRefundProcessed(Shop shop, Order order) {
        try {
            String shopName = shop.getBusinessName() != null ? shop.getBusinessName() : "CakeStore Bakery";
            String subject = String.format("Manual Refund Recorded: Order #%s at %s", order.getOrderNumber(), shopName);
            String body = String.format("Hello %s,\n\nA manual refund of ₹%s for your cancelled order #%s at %s has been recorded by the bakery. If you have questions regarding your refund settlement, please contact the bakery directly.\n\nThank you for choosing us!",
                    order.getCustomerName() != null ? order.getCustomerName() : "Customer",
                    order.getTotalAmount(),
                    order.getOrderNumber(),
                    shopName
            );

            if (order.getCustomerEmail() != null && !order.getCustomerEmail().isBlank()) {
                emailService.sendEmail(order.getCustomerEmail(), subject, body);
            }

            if (order.getCustomerPhone() != null && !order.getCustomerPhone().isBlank()) {
                String smsBody = String.format("Manual refund recorded: ₹%s for order #%s at %s. Contact the bakery for settlement details.",
                        order.getTotalAmount(), order.getOrderNumber(), shopName);
                smsService.sendSms(order.getCustomerPhone(), smsBody);
            }
        } catch (Exception e) {
            // Non-blocking notification failsafe
        }
    }

    private void notifyCustomerPaymentReceived(Shop shop, Order order) {
        try {
            if (!"PAID".equalsIgnoreCase(order.getPaymentStatus())) return;
            String shopName = shop.getBusinessName() != null ? shop.getBusinessName() : "CakeStore Bakery";
            String subject = String.format("Payment Received: Order #%s at %s", order.getOrderNumber(), shopName);
            String body = String.format("Hello %s,\n\nWe have successfully received payment of ₹%s for your order #%s at %s (Payment Mode: %s).\n\nThank you for ordering with us!",
                    order.getCustomerName() != null ? order.getCustomerName() : "Customer",
                    order.getTotalAmount(),
                    order.getOrderNumber(),
                    shopName,
                    "COD".equalsIgnoreCase(order.getPaymentMethod()) ? "Cash on Delivery" : "Online / Prepaid"
            );

            if (order.getCustomerEmail() != null && !order.getCustomerEmail().isBlank()) {
                emailService.sendEmail(order.getCustomerEmail(), subject, body);
            }

            if (order.getCustomerPhone() != null && !order.getCustomerPhone().isBlank()) {
                String smsBody = String.format("Payment received: ₹%s for order #%s at %s. Thank you!",
                        order.getTotalAmount(), order.getOrderNumber(), shopName);
                smsService.sendSms(order.getCustomerPhone(), smsBody);
            }
        } catch (Exception e) {
            // Non-blocking notification failsafe
        }
    }

    @Transactional(readOnly = true)
    public void monitorPendingPaymentOrders(java.time.LocalDateTime threshold) {
        List<Order> pendingOrders = orderRepository.findStalePaymentPendingOrders(threshold);
        if (!pendingOrders.isEmpty()) {
            log.info("Order payment monitoring: Found {} PAYMENT_PENDING order(s) placed before {}. Retaining in pending reconciliation state to protect delivery slot capacity and avoid premature cancellation.",
                    pendingOrders.size(), threshold);
            for (Order order : pendingOrders) {
                log.debug("Pending reconciliation order: id={}, orderNumber={}, shopId={}, createdAt={}, total={}",
                        order.getId(), order.getOrderNumber(), order.getShop() != null ? order.getShop().getId() : null,
                        order.getCreatedAt(), order.getTotalAmount());
            }
        }
    }

    /**
     * @deprecated Automatic cancellation of PAYMENT_PENDING orders was removed to protect
     * customers against delayed payment confirmation / webhooks.
     * This method now delegates to monitorPendingPaymentOrders without cancelling orders.
     */
    @Deprecated
    @Transactional(readOnly = true)
    public void cancelStalePaymentPendingOrders(java.time.LocalDateTime expiryTime) {
        monitorPendingPaymentOrders(expiryTime);
    }
}
