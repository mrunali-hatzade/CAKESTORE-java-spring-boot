import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import OwnerProductsPage from '@/app/dashboard/owner/products/page';
import { ProductModal } from '@/components/owner/ProductModal';
import { AuthProvider } from '@/lib/auth/AuthContext';
import { OwnerProvider } from '@/context/OwnerContext';
import { UnsavedChangesProvider } from '@/context/UnsavedChangesContext';
import { ToastProvider } from '@/components/common/Toast';
import { Category, Product } from '@/types/product';

const mockPush = vi.fn();
const mockReplace = vi.fn();

vi.mock('next/navigation', () => ({
  useRouter: () => ({
    push: mockPush,
    replace: mockReplace,
    prefetch: vi.fn(),
  }),
  usePathname: () => '/dashboard/owner/products',
  useSearchParams: () => new URLSearchParams(),
}));

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

const SAMPLE_CATEGORIES: Category[] = [
  { id: 1, shopId: 10, name: 'Chocolate Cakes', displayOrder: 1, productCount: 1 },
  { id: 2, shopId: 10, name: 'Fruit Cakes', displayOrder: 2, productCount: 1 },
];

function makeProduct(overrides: Partial<Product> = {}): Product {
  return {
    id: 101,
    shopId: 10,
    name: 'Belgian Dark Truffle',
    description: 'Rich dark chocolate ganache cake',
    price: 450,
    originalPrice: 550,
    categoryId: 1,
    categoryName: 'Chocolate Cakes',
    isEggless: true,
    allowEggChoice: false,
    inStock: true,
    imageUrl: 'https://cdn.example.com/truffle.jpg',
    variants: [
      { id: 1, name: '500g', price: 450, isAvailable: true },
      { id: 2, name: '1 kg', price: 850, isAvailable: true },
    ],
    highlights: [{ highlightText: '100% Pure Veg', displayOrder: 1 }],
    ...overrides,
  };
}

function defaultFetchRouter(
  overrides?: (url: string, init?: RequestInit) => Promise<Response> | Response | null
) {
  return vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === 'string' ? input : input.toString();

    if (overrides) {
      const custom = await overrides(url, init);
      if (custom) return custom;
    }

    if (url.includes('/api/shops/my-shop/stats')) {
      return jsonResponse({ totalOrders: 12, totalRevenue: 15000 });
    }
    if (url.includes('/api/shops/my-shop')) {
      return jsonResponse({ id: 10, businessName: 'Velvet Crumb', operational: true });
    }
    if (url.includes('/api/subscriptions/current')) {
      return jsonResponse({ id: 1, status: 'ACTIVE', planName: 'Pro' });
    }
    if (url.includes('/api/notifications/unread-summary')) {
      return jsonResponse({ byType: {} });
    }
    if (url.includes('/api/owner/categories')) {
      return jsonResponse(SAMPLE_CATEGORIES);
    }
    if (url.includes('/api/owner/products')) {
      return jsonResponse({
        content: [
          makeProduct(),
          makeProduct({
            id: 102,
            name: 'Fresh Berry Shortcake',
            categoryId: 2,
            categoryName: 'Fruit Cakes',
            price: 600,
            originalPrice: undefined,
            inStock: false,
            variants: [{ id: 3, name: '500g', price: 600, isAvailable: true }],
          }),
        ],
        totalPages: 1,
        totalElements: 2,
        number: 0,
      });
    }

    return jsonResponse({});
  });
}

function renderProductsPage() {
  return render(
    <ToastProvider>
      <AuthProvider>
        <OwnerProvider>
          <UnsavedChangesProvider>
            <OwnerProductsPage />
          </UnsavedChangesProvider>
        </OwnerProvider>
      </AuthProvider>
    </ToastProvider>
  );
}

function renderProductModal(props: Partial<React.ComponentProps<typeof ProductModal>> = {}) {
  const onClose = vi.fn();
  const onSaveSuccess = vi.fn().mockResolvedValue(undefined);

  const utils = render(
    <ToastProvider>
      <UnsavedChangesProvider>
        <ProductModal
          isOpen={true}
          onClose={onClose}
          editingProduct={null}
          categories={SAMPLE_CATEGORIES}
          onSaveSuccess={onSaveSuccess}
          {...props}
        />
      </UnsavedChangesProvider>
    </ToastProvider>
  );

  return { ...utils, onClose, onSaveSuccess };
}

describe('Owner Products Page & ProductModal (R-03.3.3)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    localStorage.clear();
    localStorage.setItem('token', 'owner-jwt-token');
    localStorage.setItem(
      'user',
      JSON.stringify({ id: 7, email: 'owner@velvetcrumb.test', role: 'OWNER', shopId: 10 })
    );
  });

  it('shows loading state initially and renders catalog products with pricing and stock status', async () => {
    const fetchMock = defaultFetchRouter();
    vi.stubGlobal('fetch', fetchMock);

    renderProductsPage();

    expect(screen.getByText(/Loading bakery catalog & categories/i)).toBeInTheDocument();

    expect(await screen.findByText('Belgian Dark Truffle')).toBeInTheDocument();
    expect(screen.getByText('Fresh Berry Shortcake')).toBeInTheDocument();
    expect(screen.getByText('₹450 – ₹850')).toBeInTheDocument();
    expect(screen.getByText('In Stock')).toBeInTheDocument();
    expect(screen.getByText('Sold Out')).toBeInTheDocument();
  });

  it('renders empty state when catalog has no products', async () => {
    const fetchMock = defaultFetchRouter((url) => {
      if (url.includes('/api/owner/products')) {
        return jsonResponse({ content: [], totalPages: 0, totalElements: 0, number: 0 });
      }
      return null;
    });
    vi.stubGlobal('fetch', fetchMock);

    renderProductsPage();

    expect(await screen.findByText('No Cakes in Catalog')).toBeInTheDocument();
  });

  it('filters by search query and category pill, and handles pagination', async () => {
    const user = userEvent.setup();
    const fetchMock = defaultFetchRouter((url) => {
      if (url.includes('/api/owner/products')) {
        return jsonResponse({
          content: [makeProduct()],
          totalPages: 2,
          totalElements: 25,
          number: url.includes('page=1') ? 1 : 0,
        });
      }
      return null;
    });
    vi.stubGlobal('fetch', fetchMock);

    renderProductsPage();
    await screen.findByText('Belgian Dark Truffle');

    const searchInput = screen.getByPlaceholderText(/Search cakes by name, description, category/i);
    fireEvent.change(searchInput, { target: { value: 'Truffle' } });

    await waitFor(() => {
      expect(
        fetchMock.mock.calls.some(([u]) => String(u).includes('search=Truffle'))
      ).toBe(true);
    });

    await user.click(await screen.findByRole('button', { name: /Chocolate Cakes/i }));
    await waitFor(() => {
      expect(
        fetchMock.mock.calls.some(([u]) => String(u).includes('categoryId=1'))
      ).toBe(true);
    });

    expect(screen.getByText(/Page 1 of 2/i)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Next' }));
    await waitFor(() => {
      expect(
        fetchMock.mock.calls.some(([u]) => String(u).includes('page=1'))
      ).toBe(true);
    });
  });

  it('requires delete confirmation, cancels cleanly, and deletes once on confirm', async () => {
    const user = userEvent.setup();
    const deleteCalls: string[] = [];

    const fetchMock = defaultFetchRouter((url, init) => {
      if (url.includes('/api/owner/products/101') && init?.method === 'DELETE') {
        deleteCalls.push(url);
        return jsonResponse({ ok: true });
      }
      return null;
    });
    vi.stubGlobal('fetch', fetchMock);

    renderProductsPage();
    await screen.findByText('Belgian Dark Truffle');

    const deleteButtons = screen.getAllByTitle('Delete Cake');
    await user.click(deleteButtons[0]);

    expect(screen.getByText('Delete Product?')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Cancel' }));
    expect(screen.queryByText('Delete Product?')).not.toBeInTheDocument();
    expect(deleteCalls).toHaveLength(0);

    await user.click(deleteButtons[0]);
    await user.click(screen.getByRole('button', { name: 'Confirm Delete' }));

    await waitFor(() => {
      expect(deleteCalls).toHaveLength(1);
    });
    expect(await screen.findByText('Cake removed from catalog')).toBeInTheDocument();
  });

  it('toggles product availability via PUT /api/owner/products/:id', async () => {
    const user = userEvent.setup();
    let putPayload = null as Record<string, unknown> | null;

    const fetchMock = defaultFetchRouter((url, init) => {
      if (url.includes('/api/owner/products/101') && init?.method === 'PUT') {
        putPayload = JSON.parse(String(init.body));
        return jsonResponse(makeProduct({ inStock: false }));
      }
      return null;
    });
    vi.stubGlobal('fetch', fetchMock);

    renderProductsPage();
    await screen.findByText('Belgian Dark Truffle');

    await user.click(screen.getAllByTitle('Click to toggle stock')[0]);

    await waitFor(() => {
      expect(putPayload).not.toBeNull();
    });
    expect(putPayload).toMatchObject({
      name: 'Belgian Dark Truffle',
      inStock: false,
      availability: false,
    });
  });

  it('renders Sold Out and toggles correctly when backend provides availability without inStock (DEF-03)', async () => {
    const user = userEvent.setup();
    let putPayload = null as Record<string, unknown> | null;

    const backendStyleProduct = makeProduct({ id: 103, name: 'Backend Availability Cake', availability: false });
    delete (backendStyleProduct as { inStock?: boolean }).inStock;

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.includes('/api/owner/products/103') && init?.method === 'PUT') {
        putPayload = JSON.parse(String(init.body));
        const updated = makeProduct({ id: 103, name: 'Backend Availability Cake', availability: true });
        delete (updated as { inStock?: boolean }).inStock;
        return jsonResponse(updated);
      }
      if (url.includes('/api/owner/products')) {
        return jsonResponse({ content: [backendStyleProduct], totalPages: 1, totalElements: 1 });
      }
      if (url.includes('/api/owner/categories')) {
        return jsonResponse([{ id: 1, name: 'Chocolate Cakes' }]);
      }
      if (url.includes('/api/owner/shop')) {
        return jsonResponse({ id: 10, name: 'Akurdi Artisan Bakes' });
      }
      return jsonResponse({});
    });
    vi.stubGlobal('fetch', fetchMock);

    renderProductsPage();
    await screen.findByText('Backend Availability Cake');

    const toggleBtn = screen.getByTitle('Click to toggle stock');
    expect(toggleBtn).toHaveTextContent('Sold Out');
    expect(screen.getByAltText('Backend Availability Cake')).toHaveClass('grayscale', 'opacity-50');

    await user.click(toggleBtn);
    await waitFor(() => expect(putPayload).not.toBeNull());
    expect(putPayload).toMatchObject({ inStock: true, availability: true });
    await waitFor(() => expect(screen.getByTitle('Click to toggle stock')).toHaveTextContent('In Stock'));
    expect(screen.getByAltText('Backend Availability Cake')).not.toHaveClass('grayscale');
  });

  it('keeps thumbnail grayscale and stock badge consistent across inStock and availability precedence (R-03.6.1)', async () => {
    const availFalseOnly = makeProduct({ id: 201, name: 'Avail False Only', availability: false });
    delete (availFalseOnly as { inStock?: boolean }).inStock;

    const inStockFalse = makeProduct({ id: 202, name: 'InStock False', inStock: false, availability: true });
    const inStockTrueWins = makeProduct({ id: 203, name: 'InStock True Wins', inStock: true, availability: false });

    const availTrueOnly = makeProduct({ id: 204, name: 'Avail True Only', availability: true });
    delete (availTrueOnly as { inStock?: boolean }).inStock;

    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes('/api/owner/products')) {
        return jsonResponse({
          content: [availFalseOnly, inStockFalse, inStockTrueWins, availTrueOnly],
          totalPages: 1,
          totalElements: 4,
        });
      }
      if (url.includes('/api/owner/categories')) {
        return jsonResponse([{ id: 1, name: 'Chocolate Cakes' }]);
      }
      if (url.includes('/api/owner/shop')) {
        return jsonResponse({ id: 10, name: 'Akurdi Artisan Bakes' });
      }
      return jsonResponse({});
    });
    vi.stubGlobal('fetch', fetchMock);

    renderProductsPage();
    await screen.findByText('Avail False Only');

    expect(screen.getByAltText('Avail False Only')).toHaveClass('grayscale', 'opacity-50');
    expect(screen.getByAltText('InStock False')).toHaveClass('grayscale', 'opacity-50');
    expect(screen.getByAltText('InStock True Wins')).not.toHaveClass('grayscale');
    expect(screen.getByAltText('Avail True Only')).not.toHaveClass('grayscale');

    const badges = screen.getAllByTitle('Click to toggle stock').map((el) => el.textContent?.trim());
    expect(badges).toEqual(['Sold Out', 'Sold Out', 'In Stock', 'In Stock']);
  });

  it('authors and submits product add-ons in ProductModal (M0 Task 2)', async () => {
    const user = userEvent.setup();
    let createdPayload: Record<string, unknown> | null = null;

    const fetchMock = defaultFetchRouter((url, init) => {
      if (url.endsWith('/api/owner/products') && init?.method === 'POST') {
        createdPayload = JSON.parse(String(init.body));
        return jsonResponse(makeProduct({ id: 301, name: 'Add-on Celebration Cake' }), 201);
      }
      return null;
    });
    vi.stubGlobal('fetch', fetchMock);

    renderProductsPage();
    await screen.findByText('Belgian Dark Truffle');

    await user.click(screen.getByRole('button', { name: /Add Cake/i }));
    await user.type(await screen.findByPlaceholderText(/Add-on \(e\.g\. Gold Topper\)/i), 'Gold Topper');
    await user.type(screen.getByPlaceholderText(/Add-on Price/i), '99');
    await user.click(screen.getByRole('button', { name: 'Add Add-on' }));
    expect(screen.getByText('Gold Topper')).toBeInTheDocument();

    const nameInput = screen.getByPlaceholderText(/Truffle/i);
    await user.type(nameInput, 'Add-on Celebration Cake');

    await user.click(screen.getByRole('button', { name: /Publish Cake to Catalog/i }));
    await waitFor(() => expect(createdPayload).not.toBeNull());
    expect(createdPayload).toMatchObject({
      name: 'Add-on Celebration Cake',
      addons: [{ name: 'Gold Topper', price: 99, isAvailable: true }],
    });
  });

  it('handles 401 unauthorized response on owner catalog load safely', async () => {
    const fetchMock = defaultFetchRouter((url) => {
      if (url.includes('/api/owner/products')) {
        return jsonResponse({ message: 'Unauthorized' }, 401);
      }
      return null;
    });
    vi.stubGlobal('fetch', fetchMock);

    renderProductsPage();

    expect(await screen.findByText('No Cakes in Catalog')).toBeInTheDocument();
    expect(screen.queryByText('Belgian Dark Truffle')).not.toBeInTheDocument();
  });

  it('creates a product with custom variants and category in ProductModal', async () => {
    const user = userEvent.setup();
    let postPayload = null as Record<string, unknown> | null;

    const fetchMock = defaultFetchRouter((url, init) => {
      if (url.endsWith('/api/owner/products') && init?.method === 'POST') {
        postPayload = JSON.parse(String(init.body));
        return jsonResponse(makeProduct({ id: 201, name: 'Lotus Biscoff Cake' }), 201);
      }
      return null;
    });
    vi.stubGlobal('fetch', fetchMock);

    const { onClose, onSaveSuccess } = renderProductModal();

    await user.type(screen.getByPlaceholderText('e.g. Belgian Dark Truffle'), 'Lotus Biscoff Cake');
    const categorySelect = screen.getByRole('combobox');
    await user.selectOptions(categorySelect, '1');

    // Add a custom variant
    await user.type(screen.getByPlaceholderText('Variant (e.g. 1.5 kg)'), '1.5 kg');
    await user.type(screen.getByPlaceholderText('Price (₹)'), '1250');
    await user.click(screen.getByRole('button', { name: '+ Add' }));
    expect(screen.getByText('1.5 kg')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Publish Cake to Catalog' }));

    await waitFor(() => {
      expect(postPayload).not.toBeNull();
    });
    expect(postPayload).toMatchObject({
      name: 'Lotus Biscoff Cake',
      categoryId: 1,
      price: 450,
    });
    expect((postPayload?.variants as Array<{ name: string; price: number }>).length).toBe(3);
    expect(onClose).toHaveBeenCalledTimes(1);
    expect(onSaveSuccess).toHaveBeenCalledTimes(1);
  });

  it('rejects compare-at price less than or equal to selling price', async () => {
    const user = userEvent.setup();
    const fetchMock = defaultFetchRouter();
    vi.stubGlobal('fetch', fetchMock);

    renderProductModal();

    await user.type(screen.getByPlaceholderText('e.g. Belgian Dark Truffle'), 'Vanilla Bean');
    await user.type(screen.getByPlaceholderText('e.g. 550 (Optional)'), '400');

    await user.click(screen.getByRole('button', { name: 'Publish Cake to Catalog' }));

    expect(
      await screen.findByText(
        'Original compare-at price must be greater than the selling price to show a discount.'
      )
    ).toBeInTheDocument();
    expect(
      fetchMock.mock.calls.some(([u, init]) => String(u).includes('/api/owner/products') && init?.method === 'POST')
    ).toBe(false);
  });

  it('edits an existing product, updates variant price, removes a variant, and saves via PUT', async () => {
    const user = userEvent.setup();
    let putPayload = null as Record<string, unknown> | null;

    const fetchMock = defaultFetchRouter((url, init) => {
      if (url.includes('/api/owner/products/101') && init?.method === 'PUT') {
        putPayload = JSON.parse(String(init.body));
        return jsonResponse(makeProduct({ name: 'Belgian Truffle Deluxe' }));
      }
      return null;
    });
    vi.stubGlobal('fetch', fetchMock);

    renderProductModal({ editingProduct: makeProduct() });

    const nameInput = screen.getByPlaceholderText('e.g. Belgian Dark Truffle');
    await user.clear(nameInput);
    await user.type(nameInput, 'Belgian Truffle Deluxe');

    // Remove the second variant ('1 kg')
    const removeButtons = screen.getAllByTitle('Remove variant');
    await user.click(removeButtons[1]);
    expect(screen.queryByText('1 kg')).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Save Changes' }));

    await waitFor(() => {
      expect(putPayload).not.toBeNull();
    });
    expect(putPayload).toMatchObject({
      name: 'Belgian Truffle Deluxe',
    });
    expect((putPayload?.variants as Array<{ name: string }>).map((v) => v.name)).toEqual(['500g']);
  });

  it('validates >5MB image upload, uploads valid photo, and preserves alt images on upload failure', async () => {
    const fetchMock = defaultFetchRouter((url, init) => {
      if (url.includes('/api/media/upload') && init?.method === 'POST') {
        return jsonResponse({ url: 'https://cdn.example.com/uploaded-main.jpg' });
      }
      return null;
    });
    vi.stubGlobal('fetch', fetchMock);

    const { container } = renderProductModal({
      editingProduct: makeProduct({
        images: [{ imageUrl: 'https://cdn.example.com/existing-alt.jpg', displayOrder: 0 }],
      }),
    });

    const fileInputs = container.querySelectorAll('input[type="file"]');
    const mainFileInput = fileInputs[0] as HTMLInputElement;
    const altFileInput = fileInputs[1] as HTMLInputElement;

    // 1. Oversized file (>5MB) rejected locally
    const bigFile = new File([new Uint8Array(6 * 1024 * 1024)], 'huge.png', { type: 'image/png' });
    fireEvent.change(mainFileInput, { target: { files: [bigFile] } });
    expect(await screen.findByText('Image must be under 5MB')).toBeInTheDocument();

    // 2. Valid main image upload succeeds
    const validFile = new File(['img-bytes'], 'cake.png', { type: 'image/png' });
    fireEvent.change(mainFileInput, { target: { files: [validFile] } });
    expect(await screen.findByText('Main photo uploaded!')).toBeInTheDocument();

    // 3. Alt image upload failure preserves existing alt image
    fetchMock.mockImplementationOnce(async () => jsonResponse({ message: 'Upload failed' }, 500));
    fireEvent.change(altFileInput, { target: { files: [validFile] } });
    expect(await screen.findByText(/Upload failed|Failed to upload photo/i)).toBeInTheDocument();
    expect(screen.getByText('Alternative Photos (1/3)')).toBeInTheDocument();
  });

  it('prevents duplicate product submission while create request is in flight', async () => {
    const user = userEvent.setup();
    let resolvePost!: (res: Response) => void;
    let postCount = 0;

    const fetchMock = defaultFetchRouter((url, init) => {
      if (url.endsWith('/api/owner/products') && init?.method === 'POST') {
        postCount += 1;
        return new Promise<Response>((resolve) => {
          resolvePost = resolve;
        });
      }
      return null;
    });
    vi.stubGlobal('fetch', fetchMock);

    renderProductModal();
    await user.type(screen.getByPlaceholderText('e.g. Belgian Dark Truffle'), 'Pistachio Rose');

    const submitBtn = screen.getByRole('button', { name: 'Publish Cake to Catalog' });
    await user.click(submitBtn);
    await user.click(submitBtn);

    expect(postCount).toBe(1);
    expect(submitBtn).toBeDisabled();

    resolvePost(jsonResponse(makeProduct({ id: 301, name: 'Pistachio Rose' }), 201));
    await waitFor(() => {
      expect(screen.getByText('New cake added to catalog!')).toBeInTheDocument();
    });
  });
});
