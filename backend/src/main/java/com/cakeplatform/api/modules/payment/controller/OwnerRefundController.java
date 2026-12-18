package com.cakeplatform.api.modules.payment.controller;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.dto.InitiateRefundRequest;
import com.cakeplatform.api.modules.payment.dto.OwnerRefundResponse;
import com.cakeplatform.api.modules.payment.dto.RejectRefundRequest;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentLedgerService;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransactionRepository;
import com.cakeplatform.api.modules.payment.ledger.OrderRefundRequest;
import com.cakeplatform.api.modules.payment.ledger.OrderRefundRequestRepository;
import com.cakeplatform.api.modules.security.ShopAccessValidator;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRepository;
import com.cakeplatform.api.security.CustomUserDetails;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/owner/refunds")
@PreAuthorize("hasAuthority('ROLE_SHOP_OWNER')")
@RequiredArgsConstructor
@Slf4j
public class OwnerRefundController {

    private final ShopAccessValidator shopAccessValidator;
    private final OrderRepository orderRepository;
    private final OrderPaymentTransactionRepository transactionRepository;
    private final OrderRefundRequestRepository refundRequestRepository;
    private final OrderPaymentLedgerService ledgerService;
    private final UserRepository userRepository;
    private final com.cakeplatform.api.modules.payment.RazorpayService razorpayService;

    /**
     * List all refund requests for the authenticated shop owner.
     */
    @GetMapping
    public ResponseEntity<List<OwnerRefundResponse>> getShopRefunds(
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        Shop shop = shopAccessValidator.validateOrderFulfillmentAccess(userDetails.getId());
        List<OrderRefundRequest> requests = refundRequestRepository.findByShopIdOrderByCreatedAtDescIdDesc(shop.getId());
        return ResponseEntity.ok(requests.stream().map(this::toResponse).collect(Collectors.toList()));
    }

    /**
     * List refund requests for a specific order.
     */
    @GetMapping("/orders/{orderId}")
    public ResponseEntity<List<OwnerRefundResponse>> getOrderRefunds(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable Long orderId) {
        Shop shop = shopAccessValidator.validateOrderFulfillmentAccess(userDetails.getId());
        Order order = orderRepository.findByIdAndShopId(orderId, shop.getId())
                .orElseThrow(() -> new IllegalArgumentException("Order not found or unauthorized"));
        List<OrderRefundRequest> requests = refundRequestRepository.findByOrderIdAndShopIdOrderByCreatedAtAscIdAsc(order.getId(), shop.getId());
        return ResponseEntity.ok(requests.stream().map(this::toResponse).collect(Collectors.toList()));
    }

    /**
     * Initiate an owner refund (draft or direct approval).
     */
    @PostMapping
    public ResponseEntity<OwnerRefundResponse> initiateRefund(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @Valid @RequestBody InitiateRefundRequest request) {

        Shop shop = shopAccessValidator.validateOrderFulfillmentAccess(userDetails.getId());
        User ownerUser = userRepository.findById(userDetails.getId()).orElse(null);

        Order order = orderRepository.findByIdAndShopId(request.getOrderId(), shop.getId())
                .orElseThrow(() -> new IllegalArgumentException("Order not found or unauthorized"));

        Long origCollectionId = request.getOriginalCollectionId();
        if (origCollectionId == null) {
            // Find latest successful collection for order
            List<OrderPaymentTransaction> collections = transactionRepository.findByOrderIdAndShopIdOrderByEffectiveAtAscIdAsc(order.getId(), shop.getId())
                    .stream()
                    .filter(tx -> "COLLECTION".equals(tx.getEntryType()))
                    .collect(Collectors.toList());
            if (collections.isEmpty()) {
                throw new IllegalStateException("Cannot initiate refund: No collection found for order " + order.getOrderNumber());
            }
            origCollectionId = collections.get(collections.size() - 1).getId();
        }

        String idempotencyKey = request.getIdempotencyKey();
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            idempotencyKey = "OWNER_REFUND_" + UUID.randomUUID().toString();
        }

        String method = request.getRefundMethod();
        if (method == null || method.isBlank()) {
            OrderPaymentTransaction origCollection = transactionRepository.findByIdAndOrderIdAndShopId(origCollectionId, order.getId(), shop.getId())
                    .orElseThrow(() -> new IllegalArgumentException("Original collection not found"));
            method = "ONLINE_GATEWAY".equals(origCollection.getPaymentMethod()) ? "GATEWAY_REFUND" : origCollection.getPaymentMethod();
        }

        OrderRefundRequest created = ledgerService.createRefundRequest(
                shop.getId(),
                order.getId(),
                origCollectionId,
                request.getAmount(),
                method,
                request.getReason(),
                idempotencyKey,
                ownerUser,
                true // Auto-approve owner-initiated refunds
        );

        return ResponseEntity.ok(toResponse(created));
    }

    /**
     * Approve a customer-submitted refund request.
     */
    @PostMapping("/{refundId}/approve")
    @org.springframework.transaction.annotation.Transactional
    public ResponseEntity<OwnerRefundResponse> approveRefund(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable Long refundId) {
        Shop shop = shopAccessValidator.validateOrderFulfillmentAccess(userDetails.getId());
        User ownerUser = userRepository.findById(userDetails.getId()).orElse(null);

        OrderRefundRequest req = refundRequestRepository.findByIdAndShopIdWithLock(refundId, shop.getId())
                .orElseThrow(() -> new IllegalArgumentException("Refund request not found or unauthorized"));

        OrderRefundRequest approved = ledgerService.approveRefundRequest(
                shop.getId(),
                req.getOrder().getId(),
                req.getId(),
                ownerUser
        );

        return ResponseEntity.ok(toResponse(approved));
    }

    /**
     * Reject a customer-submitted refund request.
     */
    @PostMapping("/{refundId}/reject")
    @org.springframework.transaction.annotation.Transactional
    public ResponseEntity<OwnerRefundResponse> rejectRefund(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable Long refundId,
            @Valid @RequestBody RejectRefundRequest request) {
        Shop shop = shopAccessValidator.validateOrderFulfillmentAccess(userDetails.getId());
        User ownerUser = userRepository.findById(userDetails.getId()).orElse(null);

        OrderRefundRequest req = refundRequestRepository.findByIdAndShopIdWithLock(refundId, shop.getId())
                .orElseThrow(() -> new IllegalArgumentException("Refund request not found or unauthorized"));

        OrderRefundRequest rejected = ledgerService.rejectRefundRequest(
                shop.getId(),
                req.getOrder().getId(),
                req.getId(),
                request.getRejectionReason(),
                ownerUser
        );

        return ResponseEntity.ok(toResponse(rejected));
    }

    /**
     * Cancel an unexecuted refund request.
     */
    @PostMapping("/{refundId}/cancel")
    @org.springframework.transaction.annotation.Transactional
    public ResponseEntity<OwnerRefundResponse> cancelRefund(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable Long refundId) {
        Shop shop = shopAccessValidator.validateOrderFulfillmentAccess(userDetails.getId());

        OrderRefundRequest req = refundRequestRepository.findByIdAndShopIdWithLock(refundId, shop.getId())
                .orElseThrow(() -> new IllegalArgumentException("Refund request not found or unauthorized"));

        OrderRefundRequest cancelled = ledgerService.cancelRefundRequest(
                shop.getId(),
                req.getOrder().getId(),
                req.getId()
        );

        return ResponseEntity.ok(toResponse(cancelled));
    }

    /**
     * Reconcile an uncertain or stuck PROCESSING refund with Razorpay.
     */
    @PostMapping("/{refundId}/reconcile")
    @org.springframework.transaction.annotation.Transactional
    public ResponseEntity<OwnerRefundResponse> reconcileRefund(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable Long refundId) {
        Shop shop = shopAccessValidator.validateOrderFulfillmentAccess(userDetails.getId());

        OrderRefundRequest req = refundRequestRepository.findByIdAndShopIdWithLock(refundId, shop.getId())
                .orElseThrow(() -> new IllegalArgumentException("Refund request not found or unauthorized"));
        Long orderId = req.getOrder().getId();

        if (!"PROCESSING".equals(req.getStatus())) {
            return ResponseEntity.ok(toResponse(req));
        }

        // If gatewayRefundId is known, query gateway for refund status
        if (req.getGatewayRefundId() != null && !req.getGatewayRefundId().isBlank()) {
            try {
                Map<String, Object> details = razorpayService.fetchRefundDetails(req.getGatewayRefundId());
                if (details != null && details.containsKey("status")) {
                    String status = String.valueOf(details.get("status"));
                    if ("processed".equalsIgnoreCase(status)) {
                        String idempotencyKey = "GATEWAY_REFUND_SETTLE_" + req.getGatewayRefundId();
                        ledgerService.executeRefund(
                                shop.getId(),
                                req.getOrder().getId(),
                                req.getId(),
                                req.getRequestedAmount(),
                                req.getGatewayRefundId(),
                                "Reconciled with Razorpay API",
                                idempotencyKey,
                                null
                        );
                        OrderRefundRequest settled = refundRequestRepository.findById(req.getId()).orElse(req);
                        return ResponseEntity.ok(toResponse(settled));
                    } else if ("failed".equalsIgnoreCase(status)) {
                        ledgerService.markRefundFailed(shop.getId(), req.getOrder().getId(), req.getId(), "Razorpay reported refund status: failed");
                        OrderRefundRequest failed = refundRequestRepository.findById(req.getId()).orElse(req);
                        return ResponseEntity.ok(toResponse(failed));
                    }
                }
            } catch (Exception e) {
                log.warn("Reconciliation query failed for gatewayRefundId {}: {}", req.getGatewayRefundId(), e.getMessage());
            }
        } else {
            // gatewayRefundId missing: check payment's refund list by idempotencyKey note
            OrderPaymentTransaction origCollection = transactionRepository.findByIdAndOrderIdAndShopId(
                    req.getOriginalCollectionId(), req.getOrder().getId(), shop.getId()).orElse(null);
            if (origCollection != null && origCollection.getGatewayPaymentId() != null) {
                try {
                    List<Map<String, Object>> refunds = razorpayService.fetchPaymentRefunds(origCollection.getGatewayPaymentId());
                    List<Map<String, Object>> matchingRefunds = new java.util.ArrayList<>();
                    for (Map<String, Object> r : refunds) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> notes = r.get("notes") instanceof Map ? (Map<String, Object>) r.get("notes") : null;
                        if (notes != null && req.getIdempotencyKey().equals(notes.get("idempotency_key"))) {
                            matchingRefunds.add(r);
                        }
                    }

                    if (matchingRefunds.size() == 1) {
                        Map<String, Object> match = matchingRefunds.get(0);
                        String rId = (String) match.get("id");
                        req.setGatewayRefundId(rId);
                        refundRequestRepository.save(req);
                        String rStatus = String.valueOf(match.get("status"));
                        if ("processed".equalsIgnoreCase(rStatus)) {
                            String idempotencyKey = "GATEWAY_REFUND_SETTLE_" + rId;
                            ledgerService.executeRefund(
                                    shop.getId(),
                                    req.getOrder().getId(),
                                    req.getId(),
                                    req.getRequestedAmount(),
                                    rId,
                                    "Reconciled with Razorpay API via idempotencyKey match",
                                    idempotencyKey,
                                    null
                            );
                            OrderRefundRequest settled = refundRequestRepository.findById(req.getId()).orElse(req);
                            return ResponseEntity.ok(toResponse(settled));
                        }
                    } else if (matchingRefunds.size() > 1) {
                        log.warn("Ambiguous reconciliation: multiple Razorpay refunds ({}) matched idempotency key {} on payment {}",
                                matchingRefunds.size(), req.getIdempotencyKey(), origCollection.getGatewayPaymentId());
                    }
                } catch (Exception e) {
                    log.warn("Reconciliation payment refund scan failed for payment {}: {}", origCollection.getGatewayPaymentId(), e.getMessage());
                }
            }
        }

        return ResponseEntity.ok(toResponse(req));
    }

    /**
     * Dispatch an approved refund:
     * - For GATEWAY_REFUND: calls RazorpayService.initiateGatewayRefund and marks PROCESSING
     * - For CASH / MANUAL_UPI: confirms offline disbursement and executes immediate ledger settlement
     */
    @PostMapping("/{refundId}/dispatch")
    @org.springframework.transaction.annotation.Transactional
    public ResponseEntity<OwnerRefundResponse> dispatchRefund(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable Long refundId,
            @RequestParam(required = false) String externalReference) {
        Shop shop = shopAccessValidator.validateOrderFulfillmentAccess(userDetails.getId());
        User ownerUser = userRepository.findById(userDetails.getId()).orElse(null);

        OrderRefundRequest req = refundRequestRepository.findByIdAndShopIdWithLock(refundId, shop.getId())
                .orElseThrow(() -> new IllegalArgumentException("Refund request not found or unauthorized"));

        if (!"APPROVED".equals(req.getStatus())) {
            // If already PROCESSING or SETTLED, return idempotent response
            if ("PROCESSING".equals(req.getStatus()) || "SETTLED".equals(req.getStatus())) {
                return ResponseEntity.ok(toResponse(req));
            }
            throw new IllegalStateException("Only refund requests in APPROVED status can be dispatched. Current status: " + req.getStatus());
        }

        if ("GATEWAY_REFUND".equalsIgnoreCase(req.getRefundMethod())) {
            // Online gateway refund initiation
            OrderPaymentTransaction origCollection = transactionRepository.findByIdAndOrderIdAndShopId(
                    req.getOriginalCollectionId(), req.getOrder().getId(), shop.getId())
                    .orElseThrow(() -> new IllegalStateException("Original collection not found for gateway refund"));

            String gatewayPaymentId = origCollection.getGatewayPaymentId();
            if (gatewayPaymentId == null || gatewayPaymentId.isBlank()) {
                throw new IllegalStateException("Original collection transaction missing gateway payment ID");
            }

            // Step 1: Pre-transition to PROCESSING before external call to protect against race conditions
            OrderRefundRequest processing = ledgerService.markRefundProcessing(
                    shop.getId(),
                    req.getOrder().getId(),
                    req.getId(),
                    null
            );

            try {
                // Step 2: Make gateway call with request idempotencyKey
                String gatewayRefundId = razorpayService.initiateGatewayRefund(
                        gatewayPaymentId,
                        req.getRequestedAmount(),
                        req.getReason(),
                        req.getIdempotencyKey()
                );

                // Step 3: Attach gatewayRefundId upon successful return
                processing = ledgerService.markRefundProcessing(
                        shop.getId(),
                        req.getOrder().getId(),
                        req.getId(),
                        gatewayRefundId
                );

                return ResponseEntity.ok(toResponse(processing));
            } catch (Exception e) {
                log.error("Gateway refund dispatch exception for refund #{}: {}", req.getId(), e.getMessage());
                // Leave status in PROCESSING with error details in failure_message for reconciliation
                processing.setFailureMessage("Gateway dispatch error: " + e.getMessage() + ". Retaining in PROCESSING for reconciliation.");
                refundRequestRepository.save(processing);
                return ResponseEntity.ok(toResponse(processing));
            }
        } else {
            // Offline refund execution (CASH, MANUAL_UPI)
            // Stable deterministic idempotency key tied to refund request id
            String idempotencyKey = "OFFLINE_REFUND_SETTLE_" + req.getId();
            OrderPaymentTransaction tx = ledgerService.executeRefund(
                    shop.getId(),
                    req.getOrder().getId(),
                    req.getId(),
                    req.getRequestedAmount(),
                    null,
                    externalReference != null && !externalReference.isBlank() ? externalReference.trim() : "Offline " + req.getRefundMethod() + " confirmed by owner",
                    idempotencyKey,
                    ownerUser
            );

            OrderRefundRequest settled = refundRequestRepository.findById(req.getId()).orElse(req);
            return ResponseEntity.ok(toResponse(settled));
        }
    }

    private OwnerRefundResponse toResponse(OrderRefundRequest r) {
        return OwnerRefundResponse.builder()
                .id(r.getId())
                .refundRef(r.getRefundRef())
                .orderId(r.getOrder() != null ? r.getOrder().getId() : null)
                .orderNumber(r.getOrder() != null ? r.getOrder().getOrderNumber() : null)
                .originalCollectionId(r.getOriginalCollectionId())
                .requestedAmount(r.getRequestedAmount())
                .currency(r.getCurrency())
                .refundMethod(r.getRefundMethod())
                .status(r.getStatus())
                .reason(r.getReason())
                .rejectionReason(r.getRejectionReason())
                .failureMessage(r.getFailureMessage())
                .gatewayRefundId(r.getGatewayRefundId())
                .idempotencyKey(r.getIdempotencyKey())
                .approvedByUserId(r.getApprovedByUser() != null ? r.getApprovedByUser().getId() : null)
                .rejectedByUserId(r.getRejectedByUser() != null ? r.getRejectedByUser().getId() : null)
                .createdAt(r.getCreatedAt())
                .updatedAt(r.getUpdatedAt())
                .build();
    }
}
