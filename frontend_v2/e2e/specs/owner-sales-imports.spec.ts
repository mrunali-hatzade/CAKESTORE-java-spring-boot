import { test, expect } from '../fixtures/auth.fixture';
import { applyStaffSessionToPage, authenticateOwnerWithCredentials } from '../helpers/owner-auth';
import { E2E_API_URL, SYNTHETIC_SECOND_OWNER } from '../helpers/test-accounts';

test.describe('M5.9 External Sales & Refund CSV Imports + History E2E', () => {
  test('downloads templates, previews/confirms SALES & REFUNDS CSVs, inspects Import History, and enforces tenant isolation', async ({
    ownerAuth,
    browser,
    request,
  }) => {
    test.setTimeout(120_000);
    const { page } = ownerAuth;
    const uniq = Date.now().toString().slice(-6);
    const saleRef = `E2E-IMP-${uniq}`;
    const refundRef = `E2E-RFND-${uniq}`;

    await page.goto('/dashboard/owner/sales-imports');
    await expect(page.getByRole('heading', { name: /External Sales & Refund CSV Import/i })).toBeVisible();

    // 1. Download SALES template
    const salesTplPromise = page.waitForEvent('download');
    await page.getByRole('button', { name: /Download Sales Template CSV/i }).click();
    const salesTpl = await salesTplPromise;
    expect(salesTpl.suggestedFilename()).toBe('cakestore-external-sales-template.csv');

    // 2. Upload SALES CSV with 1 VALID + 1 INVALID row
    const salesCsv = [
      'external_reference,sale_date,gross_amount,collection_source,payment_method,collected_amount',
      `${saleRef},2026-12-20T12:00:00,800.00,ZOMATO,OTHER,800.00`,
      `E2E-BAD-${uniq},2026-12-20T12:05:00,-50.00,ZOMATO,OTHER,0.00`,
    ].join('\n');

    await page.locator('#csv-file-input').setInputFiles({
      name: `sales-${uniq}.csv`,
      mimeType: 'text/csv',
      buffer: Buffer.from(salesCsv, 'utf-8'),
    });
    await page.getByRole('button', { name: /Upload & Preview/i }).click();

    await expect(page.getByText(/Preview Batch #/i)).toBeVisible();
    await expect(page.getByText(saleRef)).toBeVisible();

    // Confirm SALES batch -> PARTIAL_SUCCESS
    const confirmSalesWait = page.waitForResponse(
      (res) => res.url().includes('/api/owner/sales-ledger/imports/') && res.url().endsWith('/confirm')
    );
    await page.getByRole('button', { name: /Confirm Sales Import \(1 Valid\)/i }).click();
    const confirmSalesRes = await confirmSalesWait;
    expect(confirmSalesRes.status()).toBe(200);
    const salesBatch = (await confirmSalesRes.json()) as { batchId: number; status: string };
    expect(salesBatch.status).toBe('PARTIAL_SUCCESS');

    await expect(page.getByText(new RegExp(`Import Result — Batch #${salesBatch.batchId}`))).toBeVisible();

    // Open batch from confirmation result
    await page.getByRole('button', { name: new RegExp(`Inspect Batch #${salesBatch.batchId} in History`) }).click();
    await expect(page.getByText(`Import Batch #${salesBatch.batchId}`)).toBeVisible();
    await page.getByRole('button', { name: 'Close' }).first().click();

    // 3. Switch to REFUNDS mode & download template
    await page.getByRole('button', { name: /External Refund Import/i }).click();
    const refundTplPromise = page.waitForEvent('download');
    await page.getByRole('button', { name: /Download Refunds Template CSV/i }).click();
    const refundTpl = await refundTplPromise;
    expect(refundTpl.suggestedFilename()).toBe('cakestore-external-refunds-template.csv');

    // Upload REFUNDS CSV (1 valid refund + 1 over-limit refund)
    const refundCsv = [
      'external_reference,external_refund_reference,refund_amount,refunded_at,refund_payment_method,reason',
      `${saleRef},${refundRef},250.00,2026-12-21T10:00:00,UPI,Damaged box`,
      `${saleRef},E2E-OVER-${uniq},900.00,2026-12-21T10:05:00,UPI,Over limit`,
    ].join('\n');

    await page.locator('#csv-file-input').setInputFiles({
      name: `refunds-${uniq}.csv`,
      mimeType: 'text/csv',
      buffer: Buffer.from(refundCsv, 'utf-8'),
    });
    await page.getByRole('button', { name: /Upload & Preview/i }).click();
    await expect(page.getByText(refundRef)).toBeVisible();

    await page.getByRole('button', { name: /Confirm Refund Import/i }).click();
    await expect(page.getByText(/Import Result — Batch #/i)).toBeVisible();

    // 4. Reload & verify Import History persists + filters work
    await page.reload();
    await expect(page.getByText(`#${salesBatch.batchId}`)).toBeVisible();
    await page.locator('#history-type').selectOption('REFUNDS');
    await expect(page.getByText(`refunds-${uniq}.csv`)).toBeVisible();

    // 5. Tenant isolation: Owner B cannot access Owner A's batch
    const owner2Session = await authenticateOwnerWithCredentials(
      request,
      SYNTHETIC_SECOND_OWNER.email,
      SYNTHETIC_SECOND_OWNER.password
    );
    const crossRes = await request.get(`${E2E_API_URL}/api/owner/sales-ledger/imports/${salesBatch.batchId}`, {
      headers: { Authorization: `Bearer ${owner2Session.token}` },
    });
    expect(crossRes.status()).toBe(404);

    const ctx2 = await browser.newContext();
    const page2 = await ctx2.newPage();
    try {
      await applyStaffSessionToPage(page2, owner2Session);
      await page2.goto('/dashboard/owner/sales-imports');
      await expect(page2.getByRole('heading', { name: 'Import History' })).toBeVisible();
      await expect(page2.getByText(`sales-${uniq}.csv`)).toHaveCount(0);
    } finally {
      await ctx2.close();
    }
  });
});
