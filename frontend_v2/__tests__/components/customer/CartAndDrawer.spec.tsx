import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { CartItem, CartProvider, generateCartLineId, useCart } from '@/context/CartContext';
import { CartDrawer } from '@/components/customer/storefront/CartDrawer';

const mockPush = vi.fn();
vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: mockPush, replace: vi.fn(), back: vi.fn() }),
}));

vi.mock('next/image', () => ({
  default: (props: React.ImgHTMLAttributes<HTMLImageElement>) => <img {...props} alt={props.alt || ''} />,
}));

function makeItem(overrides: Partial<CartItem> = {}): CartItem {
  return {
    productId: 101,
    name: 'Belgian Chocolate Truffle',
    price: 550,
    quantity: 1,
    isEggless: true,
    shopId: 10,
    shopName: 'Akurdi Artisan Bakes',
    ...overrides,
  };
}

function CartHarness() {
  const {
    items,
    addItem,
    removeItem,
    updateQuantity,
    clearCart,
    totalPrice,
    totalItems,
    currentShopId,
    isHydrated,
    setIsCartOpen,
  } = useCart();

  const [lastResult, setLastResult] = React.useState<string>('');

  return (
    <div>
      <span data-testid="hydrated">{String(isHydrated)}</span>
      <span data-testid="total-items">{totalItems}</span>
      <span data-testid="total-price">{totalPrice}</span>
      <span data-testid="shop-id">{currentShopId ?? 'none'}</span>
      <span data-testid="line-count">{items.length}</span>
      <span data-testid="last-result">{lastResult}</span>

      <button
        type="button"
        onClick={() => setLastResult(JSON.stringify(addItem(makeItem({ variantId: 1, variantName: '500g', addonIds: [5, 2] }))))}
      >
        Add Base Item
      </button>
      <button
        type="button"
        onClick={() => setLastResult(JSON.stringify(addItem(makeItem({ variantId: 2, variantName: '1kg', price: 950 }))))}
      >
        Add Variant 1kg
      </button>
      <button
        type="button"
        onClick={() => setLastResult(JSON.stringify(addItem(makeItem({ variantId: 1, variantName: '500g', addonIds: [5, 9] }))))}
      >
        Add Different Addons
      </button>
      <button
        type="button"
        onClick={() => setLastResult(JSON.stringify(addItem(makeItem({ shopId: 99, shopName: 'Other Bakery' }))))}
      >
        Add Other Shop
      </button>
      <button type="button" onClick={() => setIsCartOpen(true)}>
        Open Drawer
      </button>
      <button type="button" onClick={() => clearCart()}>
        Clear Cart
      </button>
      <button
        type="button"
        onClick={() => {
          clearCart();
          setLastResult(
            JSON.stringify(
              addItem(
                makeItem({
                  productId: 202,
                  name: 'Other Shop Cake',
                  shopId: 99,
                  shopName: 'Other Bakery',
                })
              )
            )
          );
        }}
      >
        Switch Shop Immediately
      </button>

      {items.map((item) => (
        <div key={item.cartLineId} data-testid={`line-${item.cartLineId}`}>
          <span>{item.name}</span>
          <span>qty:{item.quantity}</span>
          <button type="button" onClick={() => updateQuantity(item.cartLineId!, item.quantity + 1)}>
            Inc {item.cartLineId}
          </button>
          <button type="button" onClick={() => updateQuantity(item.cartLineId!, 0)}>
            Zero {item.cartLineId}
          </button>
          <button type="button" onClick={() => removeItem(item.cartLineId!)}>
            Remove {item.cartLineId}
          </button>
        </div>
      ))}
    </div>
  );
}

describe('CartContext & CartDrawer', () => {
  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
    mockPush.mockReset();
    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation((url: string) => {
        if (url.includes('/coupons')) {
          return Promise.resolve(new Response(JSON.stringify([]), { status: 200, headers: { 'Content-Type': 'application/json' } }));
        }
        return Promise.resolve(
          new Response(
            JSON.stringify({
              id: 10,
              businessName: 'Akurdi Artisan Bakes',
              deliveryConfig: { deliveryEnabled: true, deliveryChargeType: 'FIXED', fixedChargeAmount: 50, minOrderForFreeDelivery: 1000 },
            }),
            { status: 200, headers: { 'Content-Type': 'application/json' } }
          )
        );
      })
    );
  });

  it('distinguishes variants/addons, merges identical lines, enforces single-shop rule, and computes totals', async () => {
    const user = userEvent.setup();

    render(
      <CartProvider>
        <CartHarness />
      </CartProvider>
    );

    await waitFor(() => expect(screen.getByTestId('hydrated')).toHaveTextContent('true'));
    expect(screen.getByTestId('line-count')).toHaveTextContent('0');

    // Add same base item twice -> merges into 1 line with quantity 2
    await user.click(screen.getByRole('button', { name: 'Add Base Item' }));
    await user.click(screen.getByRole('button', { name: 'Add Base Item' }));
    expect(screen.getByTestId('line-count')).toHaveTextContent('1');
    expect(screen.getByTestId('total-items')).toHaveTextContent('2');
    expect(screen.getByTestId('total-price')).toHaveTextContent('1100');

    // Different variant and different add-ons create distinct lines
    await user.click(screen.getByRole('button', { name: 'Add Variant 1kg' }));
    await user.click(screen.getByRole('button', { name: 'Add Different Addons' }));
    expect(screen.getByTestId('line-count')).toHaveTextContent('3');
    expect(screen.getByTestId('total-items')).toHaveTextContent('4');
    expect(screen.getByTestId('total-price')).toHaveTextContent('2600');

    // Different shop rejected without modifying cart
    await user.click(screen.getByRole('button', { name: 'Add Other Shop' }));
    expect(screen.getByTestId('last-result')).toHaveTextContent('{"success":false,"conflict":true}');
    expect(screen.getByTestId('line-count')).toHaveTextContent('3');

    // Update quantity <= 0 removes only that line
    const baseId = generateCartLineId(makeItem({ variantId: 1, addonIds: [5, 2] }));
    await user.click(screen.getByRole('button', { name: `Zero ${baseId}` }));
    expect(screen.getByTestId('line-count')).toHaveTextContent('2');

    // Clear cart
    await user.click(screen.getByRole('button', { name: 'Clear Cart' }));
    expect(screen.getByTestId('line-count')).toHaveTextContent('0');
    expect(screen.getByTestId('total-price')).toHaveTextContent('0');
    expect(screen.getByTestId('shop-id')).toHaveTextContent('none');

    // Re-add shop 10 item, then synchronously clearCart() + addItem(shop 99) in one click (DEF-01)
    await user.click(screen.getByRole('button', { name: 'Add Base Item' }));
    expect(screen.getByTestId('shop-id')).toHaveTextContent('10');
    await user.click(screen.getByRole('button', { name: 'Switch Shop Immediately' }));
    expect(screen.getByTestId('last-result')).toHaveTextContent('{"success":true}');
    expect(screen.getByTestId('shop-id')).toHaveTextContent('99');
    expect(screen.getByTestId('line-count')).toHaveTextContent('1');
    expect(screen.getByTestId('total-price')).toHaveTextContent('550');
  });

  it('hydrates from localStorage and recovers safely from malformed JSON', async () => {
    const saved = [makeItem({ quantity: 3, price: 200 })];
    localStorage.setItem('cakestore_v2_cart', JSON.stringify(saved));

    const { unmount } = render(
      <CartProvider>
        <CartHarness />
      </CartProvider>
    );

    await waitFor(() => expect(screen.getByTestId('hydrated')).toHaveTextContent('true'));
    expect(screen.getByTestId('total-items')).toHaveTextContent('3');
    expect(screen.getByTestId('total-price')).toHaveTextContent('600');
    unmount();

    // Malformed localStorage recovers cleanly to empty cart
    localStorage.setItem('cakestore_v2_cart', '{bad-json');
    render(
      <CartProvider>
        <CartHarness />
      </CartProvider>
    );

    await waitFor(() => expect(screen.getByTestId('hydrated')).toHaveTextContent('true'));
    expect(screen.getByTestId('line-count')).toHaveTextContent('0');
  });

  it('renders CartDrawer, adjusts quantities, and navigates to shop checkout', async () => {
    const user = userEvent.setup();

    render(
      <CartProvider>
        <CartHarness />
        <CartDrawer />
      </CartProvider>
    );

    await user.click(screen.getByRole('button', { name: 'Open Drawer' }));
    expect(await screen.findByText(/Your basket is empty/i)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Add Base Item' }));
    expect(await screen.findByText(/Ordering from: Akurdi Artisan Bakes/i)).toBeInTheDocument();
    expect(screen.getByText(/Proceed to Delivery & Payment/i)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /Proceed to Delivery & Payment/i }));
    expect(mockPush).toHaveBeenCalledWith('/shop/10?tab=checkout');
  });
});
