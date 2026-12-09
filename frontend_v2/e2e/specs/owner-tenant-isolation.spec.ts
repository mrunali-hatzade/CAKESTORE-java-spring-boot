import { test, expect } from '../fixtures/auth.fixture';
import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';
import { authenticateCustomerViaOtp } from '../helpers/customer-auth';
import { applyStaffSessionToPage, authenticateOwnerWithCredentials } from '../helpers/owner-auth';
import { E2E_API_URL, SYNTHETIC_SECOND_OWNER } from '../helpers/test-accounts';

test.describe('R-03.4.4 Owner Tenant Isolation & Cross-Tenant Authorization', () => {
  test('isolates products, orders, and admin endpoints across synthetic bakeries', async ({
    browser,
    ownerAuth,
    request,
  }) => {
    test.setTimeout(90_000);
    const seed = await ensureE2eCatalogSeeded(request);
    const ownerA = ownerAuth;

    const ownerBSession = await authenticateOwnerWithCredentials(
      request,
      SYNTHETIC_SECOND_OWNER.email,
      SYNTHETIC_SECOND_OWNER.password
    );

    // 1. Owner A sees only Owner A products in UI and API
    await ownerA.page.goto('/dashboard/owner/products');
    await expect(ownerA.page.getByText('E2E Belgian Truffle Cake').first()).toBeVisible();
    await expect(ownerA.page.getByText('E2E Mango Mousse Cake')).toHaveCount(0);

    // 2. Owner B sees only Owner B products in UI
    const ownerBContext = await browser.newContext();
    const ownerBPage = await ownerBContext.newPage();
    await applyStaffSessionToPage(ownerBPage, ownerBSession);
    await ownerBPage.goto('/dashboard/owner/products');
    await expect(ownerBPage.getByText('E2E Mango Mousse Cake').first()).toBeVisible();
    await expect(ownerBPage.getByText('E2E Belgian Truffle Cake')).toHaveCount(0);
    await ownerBContext.close();

    // 3. Cross-tenant product mutation is rejected by backend
    const crossUpdateRes = await request.put(
      `${E2E_API_URL}/api/owner/products/${seed.secondShopProductId}`,
      {
        headers: { Authorization: `Bearer ${ownerA.session.token}` },
        data: {
          name: 'Tampered Product',
          price: 999,
          availability: true,
          inStock: true,
        },
      }
    );
    expect([400, 403, 404]).toContain(crossUpdateRes.status());

    const crossDeleteRes = await request.delete(
      `${E2E_API_URL}/api/owner/products/${seed.secondShopProductId}`,
      {
        headers: { Authorization: `Bearer ${ownerA.session.token}` },
      }
    );
    expect([400, 403, 404]).toContain(crossDeleteRes.status());

    // 4. Create a real customer COD order on Shop A and verify Owner B cannot read or mutate it
    const customer = await authenticateCustomerViaOtp(request);
    const futureDate = new Date(Date.now() + 3 * 86400_000).toISOString().slice(0, 10);
    const createOrderRes = await request.post(`${E2E_API_URL}/api/storefront/shops/${seed.shopId}/orders`, {
      headers: { Authorization: `Bearer ${customer.token}` },
      data: {
        customerName: 'Tenant Isolation Buyer',
        customerPhone: customer.phone,
        customerEmail: 'e2e-isolation@e2e.cakestore.test',
        fulfillmentMethod: 'SELF_PICKUP',
        deliveryDate: futureDate,
        paymentMethod: 'COD',
        items: [{ productId: seed.truffleProductId, quantity: 1 }],
      },
    });
    expect(createOrderRes.ok()).toBe(true);
    const createdOrder = (await createOrderRes.json()) as { id: number; orderNumber: string };

    // Owner A can view the order; Owner B is rejected
    const ownerAGetOrder = await request.get(`${E2E_API_URL}/api/owner/orders/${createdOrder.id}`, {
      headers: { Authorization: `Bearer ${ownerA.session.token}` },
    });
    expect(ownerAGetOrder.status()).toBe(200);

    const ownerBGetOrder = await request.get(`${E2E_API_URL}/api/owner/orders/${createdOrder.id}`, {
      headers: { Authorization: `Bearer ${ownerBSession.token}` },
    });
    expect([400, 403, 404]).toContain(ownerBGetOrder.status());

    const ownerBPatchOrder = await request.patch(
      `${E2E_API_URL}/api/owner/orders/${createdOrder.id}/status`,
      {
        headers: { Authorization: `Bearer ${ownerBSession.token}` },
        data: { status: 'CONFIRMED' },
      }
    );
    expect([400, 403, 404]).toContain(ownerBPatchOrder.status());

    // 5. Owner cannot access admin endpoints (403) and unauthenticated is rejected (401)
    const ownerToAdmin = await request.get(`${E2E_API_URL}/api/admin/dashboard/stats`, {
      headers: { Authorization: `Bearer ${ownerA.session.token}` },
    });
    expect(ownerToAdmin.status()).toBe(403);

    const unauthProducts = await request.get(`${E2E_API_URL}/api/owner/products`);
    expect(unauthProducts.status()).toBe(401);
  });
});
