import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { StorefrontCheckoutTab } from '@/components/customer/storefront/tabs/StorefrontCheckoutTab';
import { CartProvider } from '@/context/CartContext';
import { CustomerAuthProvider } from '@/lib/auth/CustomerAuthContext';
import { ToastProvider } from '@/components/common/Toast';
import { Shop } from '@/types/shop';

const mockPush = vi.fn();
vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: mockPush, replace: vi.fn(), back: vi.fn() }),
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

function makeShop(overrides: Partial<Shop> = {}): Shop {
  return {
    id: 10,
    businessName: 'Akurdi Artisan Bakes',
    addressLine1: '123 Bakery Lane',
    city: 'Pune',
    state: 'Maharashtra',
    pincode: '411035',
    status: 'ACTIVE',
    deliveryConfig: {
      deliveryEnabled: true,
      deliveryChargeType: 'FIXED',
      fixedChargeAmount: 50,
      minOrderForFreeDelivery: 1000,
    },
    ...overrides,
  };
}

function seedCart(price = 600, quantity = 1) {
  localStorage.setItem(
    'cakestore_v2_cart',
    JSON.stringify([
      {
        cartLineId: '101-1-EGGLESS--',
        productId: 101,
        name: 'Belgian Chocolate Truffle',
        price,
        quantity,
        isEggless: true,
        shopId: 10,
        shopName: 'Akurdi Artisan Bakes',
        variantId: 1,
        variantName: '500g',
      },
    ])
  );
}

function renderCheckout(shop = makeShop()) {
  return render(
    <ToastProvider>
      <CustomerAuthProvider>
        <CartProvider>
          <StorefrontCheckoutTab shop={shop} onNavigateTab={vi.fn()} />
        </CartProvider>
      </CustomerAuthProvider>
    </ToastProvider>
  );
}

describe('StorefrontCheckoutTab', () => {
  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
    mockPush.mockReset();
  });

  it('renders empty-cart state when no items are in the basket', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse([])));
    renderCheckout();
    expect(await screen.findByText(/Your Store Basket is Empty/i)).toBeInTheDocument();
  });

  it('validates required customer details, phone, email, address, date, and keeps Razorpay disabled', async () => {
    const user = userEvent.setup();
    seedCart(600, 1);
    sessionStorage.setItem('cakeStoreGuestToken', 'guest-jwt-ok');
    sessionStorage.setItem('cakeStoreGuestPhone', '9876543210');

    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation((url: string) => {
        if (url.includes('/delivery-slots')) {
          return Promise.resolve(
            jsonResponse([{ id: 7, startTime: '10:00:00', endTime: '12:00:00', maxOrders: 10, active: true }])
          );
        }
        if (url.includes('/customer/addresses') || url.includes('/coupons')) {
          return Promise.resolve(jsonResponse([]));
        }
        if (url.includes('/customer/profile')) {
          return Promise.resolve(jsonResponse({}));
        }
        if (url.endsWith('/shops/10')) {
          return Promise.resolve(jsonResponse(makeShop()));
        }
        return Promise.resolve(jsonResponse([]));
      })
    );

    renderCheckout();

    expect(
      await screen.findByText(/Online payment is currently unavailable for this bakery/i)
    ).toBeInTheDocument();

    const submitBtn = screen.getByRole('button', { name: /Place Bakery Order/i });
    const form = submitBtn.closest('form') as HTMLFormElement;
    form.noValidate = true;

    await user.click(submitBtn);
    expect(await screen.findByText('Please enter your full name.')).toBeInTheDocument();

    await user.type(screen.getByPlaceholderText('e.g. Priya Sharma'), 'Priya Sharma');
    const phoneInput = screen.getByPlaceholderText('9876543210');
    await user.clear(phoneInput);
    await user.type(phoneInput, '123');
    await user.click(submitBtn);
    expect(
      await screen.findByText(/Please enter a valid 10-digit mobile number/i)
    ).toBeInTheDocument();

    await user.clear(phoneInput);
    await user.type(phoneInput, '9876543210');
    await user.type(screen.getByPlaceholderText('priya@example.com'), 'invalid-email');
    await user.click(submitBtn);
    expect(await screen.findByText('Please enter a valid email address.')).toBeInTheDocument();

    const emailInput = screen.getByPlaceholderText('priya@example.com');
    await user.clear(emailInput);
    await user.type(emailInput, 'priya@example.com');
    await user.click(submitBtn);
    expect(await screen.findByText('Please enter your delivery street address.')).toBeInTheDocument();
  });

  it('places COD self-pickup order for authenticated customer and clears cart only after success', async () => {
    const user = userEvent.setup();
    seedCart(600, 1);
    sessionStorage.setItem('cakeStoreGuestToken', 'guest-jwt-ok');
    sessionStorage.setItem('cakeStoreGuestPhone', '9876543210');

    let createdPayload: Record<string, unknown> | null = null;
    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation((url: string, init?: RequestInit) => {
        if (url.includes('/delivery-slots') || url.includes('/customer/addresses') || url.includes('/coupons')) {
          return Promise.resolve(jsonResponse([]));
        }
        if (url.includes('/customer/profile')) {
          return Promise.resolve(jsonResponse({}));
        }
        if (url.includes('/quote')) {
          return Promise.resolve(jsonResponse({ canDeliver: true, finalTotal: 600, deliveryFee: 0 }));
        }
        if (url.endsWith('/orders') && init?.method === 'POST') {
          createdPayload = JSON.parse((init.body as string) || '{}');
          return Promise.resolve(
            jsonResponse({
              id: 900,
              orderNumber: 'ORD-900',
              status: 'NEW',
              orderStatus: 'NEW',
              paymentStatus: 'PENDING',
              paymentMethod: 'COD',
              totalAmount: 600,
              createdAt: '2026-12-03T10:00:00Z',
            })
          );
        }
        if (url.endsWith('/shops/10')) {
          return Promise.resolve(jsonResponse(makeShop()));
        }
        return Promise.resolve(jsonResponse([]));
      })
    );

    const { container } = renderCheckout();

    await user.type(await screen.findByPlaceholderText('e.g. Priya Sharma'), 'Priya Sharma');
    await user.type(screen.getByPlaceholderText('priya@example.com'), 'priya@example.com');
    await user.click(screen.getByText('Bakery Store Pickup'));

    const dateInput = container.querySelector('input[type="date"]') as HTMLInputElement;
    await user.type(dateInput, '2026-12-10');

    await user.click(screen.getByRole('button', { name: /Place Bakery Order/i }));

    expect(await screen.findByText(/Order placed successfully with the bakery!/i)).toBeInTheDocument();
    expect(screen.getByText(/ORD-900/)).toBeInTheDocument();
    expect(createdPayload).toMatchObject({
      paymentMethod: 'COD',
      fulfillmentMethod: 'SELF_PICKUP',
      expectedDeliveryFee: 0,
      expectedTotal: 600,
    });
    expect(JSON.parse(localStorage.getItem('cakestore_v2_cart') || '[]')).toEqual([]);
  });

  it('preserves cart on API error and preserves owner localStorage on 401 storefront response', async () => {
    const user = userEvent.setup();
    seedCart(600, 1);
    localStorage.setItem('cakestore_token', 'owner-jwt-stay');
    sessionStorage.setItem('cakeStoreGuestToken', 'expired-guest-jwt');
    sessionStorage.setItem('cakeStoreGuestPhone', '9876543210');

    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation((url: string, init?: RequestInit) => {
        if (url.includes('/delivery-slots') || url.includes('/customer/addresses') || url.includes('/coupons')) {
          return Promise.resolve(jsonResponse([]));
        }
        if (url.includes('/customer/profile')) {
          return Promise.resolve(jsonResponse({}));
        }
        if (url.includes('/quote')) {
          return Promise.resolve(jsonResponse({ canDeliver: true, finalTotal: 600, deliveryFee: 0 }));
        }
        if (url.endsWith('/orders') && init?.method === 'POST') {
          return Promise.resolve(jsonResponse({ message: 'Guest session expired' }, 401));
        }
        if (url.endsWith('/shops/10')) {
          return Promise.resolve(jsonResponse(makeShop()));
        }
        return Promise.resolve(jsonResponse([]));
      })
    );

    const { container } = renderCheckout();

    await user.type(await screen.findByPlaceholderText('e.g. Priya Sharma'), 'Priya Sharma');
    await user.type(screen.getByPlaceholderText('priya@example.com'), 'priya@example.com');
    await user.click(screen.getByText('Bakery Store Pickup'));
    const dateInput = container.querySelector('input[type="date"]') as HTMLInputElement;
    await user.type(dateInput, '2026-12-10');

    await user.click(screen.getByRole('button', { name: /Place Bakery Order/i }));

    await waitFor(() => expect(screen.getByText(/Guest session expired/i)).toBeInTheDocument());
    expect(JSON.parse(localStorage.getItem('cakestore_v2_cart') || '[]')).toHaveLength(1);
    expect(sessionStorage.getItem('cakeStoreGuestToken')).toBeNull();
    expect(localStorage.getItem('cakestore_token')).toBe('owner-jwt-stay');
  });
});
