import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import OrderTrackingPage from '@/app/orders/[orderNumber]/page';
import { StorefrontTrackOrderTab } from '@/components/customer/storefront/tabs/StorefrontTrackOrderTab';
import { AuthProvider } from '@/lib/auth/AuthContext';
import { CustomerAuthProvider } from '@/lib/auth/CustomerAuthContext';
import { CartProvider } from '@/context/CartContext';
import { ToastProvider } from '@/components/common/Toast';
import { Order, OrderStatus } from '@/types/order';
import { Shop } from '@/types/shop';

vi.mock('next/navigation', () => ({
  useParams: () => ({ orderNumber: 'ORD-1001' }),
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), back: vi.fn() }),
  usePathname: () => '/orders/ORD-1001',
}));

vi.mock('next/image', () => ({
  default: (props: React.ImgHTMLAttributes<HTMLImageElement>) => <img {...props} alt={props.alt || ''} />,
}));

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

function makeOrder(status: OrderStatus | string = 'NEW'): Order {
  return {
    id: 1001,
    orderNumber: 'ORD-1001',
    shopId: 10,
    shopName: 'Akurdi Artisan Bakes',
    customerName: 'Riya Verma',
    customerPhone: '9876543210',
    totalAmount: 750,
    status: status as OrderStatus,
    orderStatus: status,
    paymentStatus: 'PAID',
    paymentMethod: 'COD',
    fulfillmentMethod: 'SELF_PICKUP',
    createdAt: '2026-12-03T09:00:00Z',
    items: [
      {
        id: 1,
        productId: 50,
        productName: 'Red Velvet Cake',
        quantity: 1,
        unitPrice: 750,
      },
    ],
  };
}

const mockShop: Shop = {
  id: 10,
  businessName: 'Akurdi Artisan Bakes',
  addressLine1: '123 Bakery Lane',
  city: 'Pune',
  state: 'Maharashtra',
  pincode: '411035',
  status: 'ACTIVE',
};

describe('Customer Order Tracking & Lifecycle States', () => {
  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
  });

  it('requires OTP verification on OrderTrackingPage when unauthenticated and reveals order + refund section after verify', async () => {
    const user = userEvent.setup();

    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation((url: string, init?: RequestInit) => {
        const headers = (init?.headers || {}) as Record<string, string>;
        if (url.includes('/tracking/request-otp')) {
          return Promise.resolve(
            jsonResponse({ channel: 'SMS', smsConfigured: true, emailConfigured: false, message: 'Sent' })
          );
        }
        if (url.includes('/tracking/verify-otp')) {
          return Promise.resolve(jsonResponse({ token: 'guest-otp-jwt' }));
        }
        if (url.includes('/orders/ORD-1001/refund-status')) {
          return Promise.resolve(
            jsonResponse({
              orderNumber: 'ORD-1001',
              orderStatus: 'CONFIRMED',
              financialStatus: 'SETTLED',
              totalOrderAmount: 750,
              settledCollections: 750,
              settledRefunds: 0,
              refundableCapacity: 750,
              refundRequests: [],
            })
          );
        }
        if (url.includes('/orders/ORD-1001')) {
          if (!headers.Authorization) {
            return Promise.resolve(jsonResponse({ message: 'OTP required' }, 401));
          }
          return Promise.resolve(jsonResponse(makeOrder('CONFIRMED')));
        }
        if (url.includes('/shops/10')) {
          return Promise.resolve(jsonResponse(mockShop));
        }
        return Promise.resolve(jsonResponse([]));
      })
    );

    render(
      <ToastProvider>
        <AuthProvider>
          <CustomerAuthProvider>
            <CartProvider>
              <OrderTrackingPage />
            </CartProvider>
          </CustomerAuthProvider>
        </AuthProvider>
      </ToastProvider>
    );

    expect(await screen.findByText('Verify Phone to Track Order')).toBeInTheDocument();

    await user.type(screen.getByPlaceholderText('98765 43210'), '9876543210');
    await user.click(screen.getByRole('button', { name: /Send Verification Code/i }));

    await user.type(await screen.findByPlaceholderText('123456'), '123456');
    await user.click(screen.getByRole('button', { name: /Verify & View Order/i }));

    expect(await screen.findByText(/Red Velvet Cake/i)).toBeInTheDocument();
    expect(screen.getByText(/Refunds & Eligibility/i)).toBeInTheDocument();
    expect(sessionStorage.getItem('cakeStoreGuestToken')).toBe('guest-otp-jwt');
  });

  it('renders supported order lifecycle states (NEW, CONFIRMED, PREPARING, READY, COMPLETED, CANCELLED) and unknown status safely', async () => {
    sessionStorage.setItem('cakeStoreGuestToken', 'guest-otp-jwt');
    sessionStorage.setItem('cakeStoreGuestPhone', '9876543210');

    const statuses = ['NEW', 'CONFIRMED', 'PREPARING', 'READY', 'COMPLETED', 'CANCELLED', 'UNKNOWN_STATE'];

    for (const st of statuses) {
      vi.stubGlobal(
        'fetch',
        vi.fn().mockImplementation((url: string) => {
          if (url.includes('/orders/ORD-1001/refund-status')) {
            return Promise.resolve(
              jsonResponse({
                orderNumber: 'ORD-1001',
                orderStatus: st,
                financialStatus: 'SETTLED',
                totalOrderAmount: 750,
                settledCollections: 750,
                settledRefunds: 0,
                refundableCapacity: 750,
                refundRequests: [],
              })
            );
          }
          if (url.includes('/orders/ORD-1001')) {
            return Promise.resolve(jsonResponse(makeOrder(st)));
          }
          return Promise.resolve(jsonResponse(mockShop));
        })
      );

      const { unmount } = render(
        <ToastProvider>
          <AuthProvider>
            <CustomerAuthProvider>
              <CartProvider>
                <OrderTrackingPage />
              </CartProvider>
            </CustomerAuthProvider>
          </AuthProvider>
        </ToastProvider>
      );

      expect(await screen.findByText(/Red Velvet Cake/i)).toBeInTheDocument();
      unmount();
    }
  });

  it('handles unverified/missing order lookup on OrderTrackingPage and clears only guest session on 401 in StorefrontTrackOrderTab', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(jsonResponse({ message: 'Order not found' }, 404))
    );

    const { unmount } = render(
      <ToastProvider>
        <AuthProvider>
          <CustomerAuthProvider>
            <CartProvider>
              <OrderTrackingPage />
            </CartProvider>
          </CustomerAuthProvider>
        </AuthProvider>
      </ToastProvider>
    );
    expect(await screen.findByText('Verify Phone to Track Order')).toBeInTheDocument();
    unmount();

    // StorefrontTrackOrderTab 401 clears guest sessionStorage without touching owner localStorage
    localStorage.setItem('cakestore_token', 'owner-jwt-intact');
    sessionStorage.setItem('cakeStoreGuestToken', 'expired-guest-jwt');
    sessionStorage.setItem('cakeStoreGuestPhone', '9876543210');

    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(jsonResponse({ message: 'Unauthorized' }, 401))
    );

    render(
      <ToastProvider>
        <CustomerAuthProvider>
          <StorefrontTrackOrderTab shop={mockShop} />
        </CustomerAuthProvider>
      </ToastProvider>
    );

    await waitFor(() => expect(sessionStorage.getItem('cakeStoreGuestToken')).toBeNull());
    expect(localStorage.getItem('cakestore_token')).toBe('owner-jwt-intact');
    expect(screen.getByPlaceholderText('Enter 10-digit number')).toBeInTheDocument();
  });
});
