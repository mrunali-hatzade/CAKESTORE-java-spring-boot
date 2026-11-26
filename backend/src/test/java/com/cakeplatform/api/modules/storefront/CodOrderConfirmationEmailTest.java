package com.cakeplatform.api.modules.storefront;

import com.cakeplatform.api.modules.notification.EmailService;
import com.cakeplatform.api.modules.notification.NotificationService;
import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderItem;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.product.Product;
import com.cakeplatform.api.modules.product.ProductAddon;
import com.cakeplatform.api.modules.product.ProductRepository;
import com.cakeplatform.api.modules.product.ProductVariant;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopDeliveryConfig;
import com.cakeplatform.api.modules.shop.ShopDeliveryConfigRepository;
import com.cakeplatform.api.modules.shop.ShopDeliverySlot;
import com.cakeplatform.api.modules.shop.ShopDeliverySlotRepository;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.shop.ShopStatus;
import com.cakeplatform.api.modules.storefront.dto.GuestOrderRequest;
import com.cakeplatform.api.modules.storefront.dto.StorefrontOrderItem;
import com.cakeplatform.api.modules.subscription.Subscription;
import com.cakeplatform.api.modules.subscription.SubscriptionRepository;
import com.cakeplatform.api.modules.subscription.SubscriptionStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class CodOrderConfirmationEmailTest {

    @Mock
    private ShopRepository shopRepository;

    @Mock
    private ProductRepository productRepository;

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private com.cakeplatform.api.modules.shop.CouponRepository couponRepository;

    @Mock
    private NotificationService notificationService;

    @Mock
    private ShopDeliverySlotRepository deliverySlotRepository;

    @Mock
    private ShopDeliveryConfigRepository shopDeliveryConfigRepository;

    @Mock
    private SubscriptionRepository subscriptionRepository;

    @Mock
    private EmailService emailService;

    @InjectMocks
    private CustomerStorefrontService storefrontService;

    private Shop mockShop;
    private Product mockProduct;
    private ShopDeliverySlot mockSlot;

    @BeforeEach
    void setUp() {
        storefrontService.setEmailService(emailService);
        storefrontService.clearCodConfirmationEmailDeduplicationCache();

        mockShop = new Shop();
        mockShop.setId(1L);
        mockShop.setBusinessName("Sweet Delights Bakery");
        mockShop.setPhone("+919876543210");
        mockShop.setEmail("contact@sweetdelights.com");
        mockShop.setAddress("123 Baker Street, Indiranagar");
        mockShop.setCity("Bengaluru");
        mockShop.setStatus(ShopStatus.ACTIVE);
        mockShop.setIsOwnerEnabled(true);
        mockShop.setIsMarketplaceRestricted(false);

        mockSlot = new ShopDeliverySlot();
        mockSlot.setId(10L);
        mockSlot.setIsActive(true);
        mockSlot.setDayOfWeek("EVERYDAY");
        mockSlot.setStartTime(java.time.LocalTime.of(10, 0));
        mockSlot.setEndTime(java.time.LocalTime.of(12, 0));
        mockSlot.setMaxOrders(10);
        mockShop.getDeliverySlots().add(mockSlot);

        Subscription activeSub = new Subscription();
        activeSub.setId(1L);
        activeSub.setStatus(SubscriptionStatus.ACTIVE);
        activeSub.setExpiryDate(LocalDateTime.now().plusDays(30));
        lenient().when(subscriptionRepository.findFirstByShopIdOrderByCreatedAtDesc(1L))
                .thenReturn(Optional.of(activeSub));

        mockProduct = new Product();
        mockProduct.setId(100L);
        mockProduct.setName("Belgian Chocolate Cake");
        mockProduct.setPrice(BigDecimal.valueOf(500.00));
        mockProduct.setAvailability(true);
        mockProduct.setStatus("ACTIVE");
        mockProduct.setAllowEggChoice(true);
        mockProduct.setEgglessPriceDiff(BigDecimal.valueOf(50.00));

        ProductVariant variant = new ProductVariant();
        variant.setId(5L);
        variant.setName("1 Kg");
        variant.setPrice(BigDecimal.valueOf(650.00));
        variant.setIsAvailable(true);
        mockProduct.getVariants().add(variant);

        ProductAddon candleAddon = new ProductAddon();
        candleAddon.setId(20L);
        candleAddon.setName("Birthday Candle Set");
        candleAddon.setPrice(BigDecimal.valueOf(30.00));
        candleAddon.setIsAvailable(true);
        mockProduct.getAddons().add(candleAddon);

        lenient().when(shopRepository.findById(1L)).thenReturn(Optional.of(mockShop));
        lenient().when(productRepository.findByIdAndShopId(100L, 1L)).thenReturn(Optional.of(mockProduct));
        lenient().when(deliverySlotRepository.findByIdAndShopIdWithLock(10L, 1L)).thenReturn(Optional.of(mockSlot));
        lenient().when(orderRepository.countActiveOrdersForSlotAndDate(eq(10L), any(LocalDate.class))).thenReturn(0L);

        // Echo order on save
        lenient().when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> {
            Order o = invocation.getArgument(0);
            if (o.getId() == null) {
                o.setId(999L);
            }
            return o;
        });

        ShopDeliveryConfig deliveryConfig = new ShopDeliveryConfig();
        deliveryConfig.setDeliveryChargeType("FIXED");
        deliveryConfig.setFixedChargeAmount(BigDecimal.valueOf(40.00));
        deliveryConfig.setMinOrderForFreeDelivery(BigDecimal.valueOf(1000.00));
        lenient().when(shopDeliveryConfigRepository.findByShopId(1L)).thenReturn(Optional.of(deliveryConfig));
    }

    private GuestOrderRequest createValidCodRequest(String customerEmail) {
        GuestOrderRequest request = new GuestOrderRequest();
        request.setCustomerName("Priya Sharma");
        request.setCustomerEmail(customerEmail);
        request.setCustomerPhone("+919876543210");
        request.setPaymentMethod("COD");
        request.setFulfillmentMethod("HOME_DELIVERY");
        request.setDeliveryAddress("Flat 402, Sunshine Apartments, Bengaluru");
        request.setDeliveryPincode("560038");
        request.setDeliveryDate(LocalDate.now().plusDays(2));
        request.setDeliverySlotId(10L);
        request.setSpecialInstructions("Please deliver before noon");

        StorefrontOrderItem item = new StorefrontOrderItem();
        item.setProductId(100L);
        item.setVariantId(5L);
        item.setQuantity(1);
        item.setDietaryPreference("EGGLESS");
        item.setCakeMessage("Happy Birthday!");
        item.setAddonIds(List.of(20L));
        request.setItems(List.of(item));

        return request;
    }

    @Test
    @DisplayName("COD-EMAIL-01: Successful COD order with valid email dispatches complete confirmation email")
    void testSuccessfulCodOrderWithValidEmailDispatchesConfirmationEmail() {
        String validEmail = "priya.sharma@example.com";
        GuestOrderRequest request = createValidCodRequest(validEmail);

        Order placedOrder = storefrontService.placeGuestOrder(1L, request);
        assertNotNull(placedOrder);
        assertEquals("NEW", placedOrder.getOrderStatus());
        assertEquals("PENDING", placedOrder.getPaymentStatus());
        assertEquals("COD", placedOrder.getPaymentMethod());

        ArgumentCaptor<String> recipientCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> subjectCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> bodyCaptor = ArgumentCaptor.forClass(String.class);

        verify(emailService, times(1)).sendEmail(recipientCaptor.capture(), subjectCaptor.capture(), bodyCaptor.capture());

        assertEquals(validEmail, recipientCaptor.getValue());

        String subject = subjectCaptor.getValue();
        assertTrue(subject.contains(placedOrder.getOrderNumber()), "Subject must contain order number");
        assertTrue(subject.contains("Sweet Delights Bakery"), "Subject must contain bakery name");
        assertTrue(subject.contains("Cash on Delivery"), "Subject must mention Cash on Delivery");

        String body = bodyCaptor.getValue();
        // 1. Order Number
        assertTrue(body.contains(placedOrder.getOrderNumber()));
        // 2. Bakery Details
        assertTrue(body.contains("Sweet Delights Bakery"));
        assertTrue(body.contains("+919876543210"));
        assertTrue(body.contains("contact@sweetdelights.com"));
        // 3. Products, variants, preferences, addons
        assertTrue(body.contains("Belgian Chocolate Cake"));
        assertTrue(body.contains("1 Kg"));
        assertTrue(body.contains("Eggless") || body.contains("EGGLESS"));
        assertTrue(body.contains("Happy Birthday!"));
        assertTrue(body.contains("Birthday Candle Set"));
        // 4. Financials
        assertTrue(body.contains("Subtotal"));
        assertTrue(body.contains("Delivery Fee"));
        assertTrue(body.contains("Total Amount"));
        // 5. Fulfillment & Address
        assertTrue(body.contains("Home Delivery"));
        assertTrue(body.contains("Flat 402, Sunshine Apartments, Bengaluru"));
        // 6. Expected Delivery
        assertTrue(body.contains(placedOrder.getDeliveryDate().toString()));
        // 7. Payment method & status
        assertTrue(body.contains("Cash on Delivery (COD)"));
        assertTrue(body.contains("Pending"));
        // 8. Tracking instructions
        assertTrue(body.contains("/orders/" + placedOrder.getOrderNumber()));
    }

    @Test
    @DisplayName("COD-EMAIL-02: COD order without email (null) succeeds and skips email delivery")
    void testCodOrderWithoutEmailSucceeds() {
        GuestOrderRequest request = createValidCodRequest(null);

        Order placedOrder = storefrontService.placeGuestOrder(1L, request);
        assertNotNull(placedOrder);
        assertNull(placedOrder.getCustomerEmail());
        assertEquals("NEW", placedOrder.getOrderStatus());

        verify(emailService, never()).sendEmail(any(), any(), any());
    }

    @Test
    @DisplayName("COD-EMAIL-03: COD order with blank or whitespace email succeeds and skips email delivery")
    void testCodOrderWithBlankEmailSucceeds() {
        GuestOrderRequest request = createValidCodRequest("   ");

        Order placedOrder = storefrontService.placeGuestOrder(1L, request);
        assertNotNull(placedOrder);
        assertEquals("NEW", placedOrder.getOrderStatus());

        verify(emailService, never()).sendEmail(any(), any(), any());
    }

    @Test
    @DisplayName("COD-EMAIL-04: COD order with invalid email format does not block order placement")
    void testCodOrderWithInvalidEmailDoesNotBlockPlacement() {
        GuestOrderRequest request = createValidCodRequest("invalid-not-an-email");

        Order placedOrder = storefrontService.placeGuestOrder(1L, request);
        assertNotNull(placedOrder);
        assertEquals("NEW", placedOrder.getOrderStatus());
        assertEquals("invalid-not-an-email", placedOrder.getCustomerEmail());

        verify(emailService, never()).sendEmail(any(), any(), any());
    }

    @Test
    @DisplayName("COD-EMAIL-05: Failed order creation does not trigger an email")
    void testFailedOrderCreationDoesNotTriggerEmail() {
        GuestOrderRequest request = createValidCodRequest("customer@example.com");
        // Force slot to be in the past to trigger validation failure
        request.setDeliveryDate(LocalDate.now().minusDays(1));

        assertThrows(IllegalArgumentException.class, () -> storefrontService.placeGuestOrder(1L, request));

        verify(emailService, never()).sendEmail(any(), any(), any());
    }

    @Test
    @DisplayName("COD-EMAIL-06: Duplicate requests or retries do not trigger duplicate confirmation emails")
    void testDuplicateRequestsDoNotTriggerDuplicateEmails() {
        GuestOrderRequest request = createValidCodRequest("repeat@example.com");

        Order placedOrder = storefrontService.placeGuestOrder(1L, request);
        assertNotNull(placedOrder);
        verify(emailService, times(1)).sendEmail(any(), any(), any());

        // Attempting to dispatch confirmation again for same order number
        boolean secondDispatch = storefrontService.sendCodOrderConfirmationEmail(placedOrder);
        assertFalse(secondDispatch, "Duplicate dispatch must return false");

        // Email service should still only have been called once
        verify(emailService, times(1)).sendEmail(any(), any(), any());
    }

    @Test
    @DisplayName("COD-EMAIL-07: Cancelled or failed orders are rejected from COD confirmation dispatch")
    void testCancelledOrFailedOrdersDoNotTriggerConfirmation() {
        Order order = new Order();
        order.setOrderNumber("ORD-CANCELLED-1");
        order.setPaymentMethod("COD");
        order.setCustomerEmail("customer@example.com");
        order.setOrderStatus("CANCELLED");
        order.setPaymentStatus("PENDING");

        boolean sent = storefrontService.sendCodOrderConfirmationEmail(order);
        assertFalse(sent, "Cancelled orders must not receive COD order confirmation");
        verify(emailService, never()).sendEmail(any(), any(), any());
    }

    @Test
    @DisplayName("COD-EMAIL-08: Email delivery failure does not roll back or fail order placement")
    void testEmailDeliveryFailureDoesNotRollBackOrder() {
        doThrow(new RuntimeException("Simulated Resend API Network Timeout"))
                .when(emailService).sendEmail(any(), any(), any());

        GuestOrderRequest request = createValidCodRequest("timeout.customer@example.com");

        assertDoesNotThrow(() -> {
            Order placedOrder = storefrontService.placeGuestOrder(1L, request);
            assertNotNull(placedOrder);
            assertEquals("NEW", placedOrder.getOrderStatus());
        });
    }

    @Test
    @DisplayName("COD-EMAIL-09: Online payment orders (ONLINE_PAYMENT) are blocked by Slice 1 containment and do not trigger email")
    void testOnlinePaymentOrdersDoNotTriggerCodConfirmationEmail() {
        GuestOrderRequest request = createValidCodRequest("online.buyer@example.com");
        request.setPaymentMethod("ONLINE_PAYMENT");

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                storefrontService.placeGuestOrder(1L, request));
        assertTrue(ex.getMessage().contains("Online payment is currently unavailable"));

        verify(emailService, never()).sendEmail(any(), any(), any());
    }

    @Test
    @DisplayName("COD-EMAIL-10: Self-pickup COD order includes store pickup instructions and bakery location")
    void testSelfPickupCodOrderIncludesPickupDetails() {
        GuestOrderRequest request = createValidCodRequest("pickup.customer@example.com");
        request.setFulfillmentMethod("SELF_PICKUP");
        request.setDeliverySlotId(null);

        Order placedOrder = storefrontService.placeGuestOrder(1L, request);
        assertNotNull(placedOrder);
        assertEquals("SELF_PICKUP", placedOrder.getFulfillmentMethod());

        ArgumentCaptor<String> bodyCaptor = ArgumentCaptor.forClass(String.class);
        verify(emailService, times(1)).sendEmail(any(), any(), bodyCaptor.capture());

        String body = bodyCaptor.getValue();
        assertTrue(body.contains("Self-Pickup / Store Pickup"));
        assertTrue(body.contains("Pickup Details"));
    }

    @Test
    @DisplayName("COD-EMAIL-11: isValidCustomerEmail classifier correctly classifies test vectors")
    void testIsValidCustomerEmailClassifier() {
        assertTrue(CustomerStorefrontService.isValidCustomerEmail("customer@example.com"));
        assertTrue(CustomerStorefrontService.isValidCustomerEmail("CUSTOMER@DOMAIN.CO.IN"));
        assertTrue(CustomerStorefrontService.isValidCustomerEmail("first.last+tag@sub.domain.org"));

        assertFalse(CustomerStorefrontService.isValidCustomerEmail(null));
        assertFalse(CustomerStorefrontService.isValidCustomerEmail(""));
        assertFalse(CustomerStorefrontService.isValidCustomerEmail("   "));
        assertFalse(CustomerStorefrontService.isValidCustomerEmail("invalid-email"));
        assertFalse(CustomerStorefrontService.isValidCustomerEmail("@domain.com"));
        assertFalse(CustomerStorefrontService.isValidCustomerEmail("user@"));
        assertFalse(CustomerStorefrontService.isValidCustomerEmail("user@domain"));
    }

    @Test
    @DisplayName("COD-EMAIL-12: Email content does not leak internal tokens, OTPs, or database IDs")
    void testEmailContentDoesNotLeakSensitiveTokens() {
        GuestOrderRequest request = createValidCodRequest("secure.customer@example.com");
        Order placedOrder = storefrontService.placeGuestOrder(1L, request);

        ArgumentCaptor<String> bodyCaptor = ArgumentCaptor.forClass(String.class);
        verify(emailService, times(1)).sendEmail(any(), any(), bodyCaptor.capture());

        String body = bodyCaptor.getValue();
        assertFalse(body.contains("password"), "Body must not leak password");
        assertFalse(body.contains("otp"), "Body must not contain OTP");
        assertFalse(body.contains("token"), "Body must not contain token");
        assertFalse(body.contains("secret"), "Body must not contain secret");
    }
}
