import { test, expect } from '../fixtures/auth.fixture';
import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';
import { applyStaffSessionToPage, authenticateOwnerWithCredentials } from '../helpers/owner-auth';
import { E2E_API_URL, SYNTHETIC_SECOND_OWNER } from '../helpers/test-accounts';

test.describe('M5.9 Manual External Orders E2E', () => {
  test('unauthenticated user is redirected to login', async ({ page }) => {
    await page.goto('/dashboard/owner/external-orders');
    await expect(page).toHaveURL(/\/login/);
  });

  test('creates QUICK_TOTAL, ITEMIZED_CUSTOM, ITEMIZED_CATALOG orders, filters list, updates prep status, and enforces tenant isolation', async ({
    ownerAuth,
    browser,
    request,
  }) => {
    test.setTimeout(120_000);
    await ensureE2eCatalogSeeded(request);
    const { page, session } = ownerAuth;
    const uniqueSuffix = Date.now().toString().slice(-6);

    await page.goto('/dashboard/owner/external-orders');
    await expect(page.getByRole('heading', { name: 'Manual External Orders' })).toBeVisible();

    // Switch to New External Order tab
    await page.getByRole('button', { name: /New External Order/i }).click();

    // 1. Validation check on QUICK_TOTAL
    await page.getByRole('button', { name: /Record External Order/i }).click();
    await expect(page.getByText(/Gross amount must be greater than zero/i)).toBeVisible();

    // 2. Create QUICK_TOTAL with independent collectionSource=BAKERY_DIRECT & paymentMethod=UPI
    const quickRef = `E2E-QT-${uniqueSuffix}`;
    await page.locator('#external-ref').fill(quickRef);
    await page.locator('#customer-name').fill('E2E Quick Guest');
    await page.locator('#gross-amount').fill('650');
    await page.locator('#col-source-0').selectOption('BAKERY_DIRECT');
    await page.locator('#col-method-0').selectOption('UPI');
    await page.locator('#col-amount-0').fill('650');

    const qtWait = page.waitForResponse(
      (res) => res.url().includes('/api/owner/sales-ledger/external-orders') && res.request().method() === 'POST'
    );
    await page.getByRole('button', { name: /Record External Order/i }).click();
    const qtRes = await qtWait;
    expect(qtRes.status()).toBe(201);
    const qtBody = (await qtRes.json()) as { salesEntryId: number; customerPayable: number };
    expect(qtBody.customerPayable).toBe(650);
    await expect(page.getByText(new RegExp(`External Order #${qtBody.salesEntryId} Recorded`))).toBeVisible();

    // 3. Create ITEMIZED_CUSTOM
    const customRef = `E2E-CUST-${uniqueSuffix}`;
    await page.locator('#external-ref').fill(customRef);
    await page.locator('#order-entry-mode').selectOption('ITEMIZED_CUSTOM');
    await page.getByLabel('Custom Item Name').fill('Custom Mango Tart');
    await page.getByLabel('Custom Unit Price').fill('320');
    await page.locator('#col-amount-0').fill('320');
    const custWait = page.waitForResponse(
      (res) => res.url().includes('/api/owner/sales-ledger/external-orders') && res.request().method() === 'POST'
    );
    await page.getByRole('button', { name: /Record External Order/i }).click();
    const custRes = await custWait;
    expect(custRes.status()).toBe(201);

    // 4. Create ITEMIZED_CATALOG
    const catRef = `E2E-CAT-${uniqueSuffix}`;
    await page.locator('#external-ref').fill(catRef);
    await page.locator('#order-entry-mode').selectOption('ITEMIZED_CATALOG');
    await page.getByRole('button', { name: /Add Catalog Item/i }).click();
    await page.locator('#col-amount-0').fill('0');
    const catWait = page.waitForResponse(
      (res) => res.url().includes('/api/owner/sales-ledger/external-orders') && res.request().method() === 'POST'
    );
    await page.getByRole('button', { name: /Record External Order/i }).click();
    const catRes = await catWait;
    expect(catRes.status()).toBe(201);

    // 5. Switch to Orders & Prep tab, filter, open details, and update prep status
    await page.getByRole('button', { name: /Orders & Prep/i }).click();
    await expect(page.getByText(quickRef)).toBeVisible();

    await page.locator('#filter-channel').selectOption('ZOMATO');
    await page.locator('#filter-prep').selectOption('NEW');
    await expect(page.getByText(quickRef)).toBeVisible();

    const row = page.locator('tr', { hasText: quickRef });
    await row.getByRole('button', { name: /Details/i }).click();
    await expect(page.getByText(`External Order #${qtBody.salesEntryId}`)).toBeVisible();

    await page.getByRole('button', { name: /Mark as ACCEPTED/i }).click();
    await expect(page.getByRole('button', { name: /Mark as PREPARING/i })).toBeVisible();

    // 6. Tenant isolation: Owner B cannot access Owner A's order
    const owner2Session = await authenticateOwnerWithCredentials(
      request,
      SYNTHETIC_SECOND_OWNER.email,
      SYNTHETIC_SECOND_OWNER.password
    );
    const crossRes = await request.get(`${E2E_API_URL}/api/owner/sales-ledger/external-orders/${qtBody.salesEntryId}`, {
      headers: { Authorization: `Bearer ${owner2Session.token}` },
    });
    expect(crossRes.status()).toBe(404);

    const ctx2 = await browser.newContext();
    const page2 = await ctx2.newPage();
    try {
      await applyStaffSessionToPage(page2, owner2Session);
      await page2.goto('/dashboard/owner/external-orders');
      await expect(page2.getByRole('heading', { name: 'Manual External Orders' })).toBeVisible();
      await expect(page2.getByText(quickRef)).toHaveCount(0);
    } finally {
      await ctx2.close();
    }

    // Also verify Owner A token works on direct GET
    const ownGet = await request.get(`${E2E_API_URL}/api/owner/sales-ledger/external-orders/${qtBody.salesEntryId}`, {
      headers: { Authorization: `Bearer ${session.token}` },
    });
    expect(ownGet.status()).toBe(200);
  });
});
