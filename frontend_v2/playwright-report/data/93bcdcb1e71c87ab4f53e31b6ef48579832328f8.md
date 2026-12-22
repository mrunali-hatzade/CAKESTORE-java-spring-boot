# Instructions

- Following Playwright test failed.
- Explain why, be concise, respect Playwright best practices.
- Provide a snippet of code with the fix, if possible.

# Test info

- Name: owner-sales-imports.spec.ts >> M5.9 External Sales & Refund CSV Imports + History E2E >> downloads templates, previews/confirms SALES & REFUNDS CSVs, inspects Import History, and enforces tenant isolation
- Location: e2e\specs\owner-sales-imports.spec.ts:6:3

# Error details

```
Error: expect(locator).toBeVisible() failed

Locator: getByText('#1')
Expected: visible
Timeout: 15000ms
Error: element(s) not found

Call log:
  - Expect "toBeVisible" getByText('#1') with timeout 15000ms
  - waiting for getByText('#1')

```

```yaml
- complementary:
  - link "E2E Artisan Bakery Verified":
    - /url: /dashboard/owner
    - img
    - text: E2E Artisan Bakery
    - img
    - text: Verified
  - navigation:
    - link "Overview":
      - /url: /dashboard/owner
      - img
      - text: Overview
    - link "Products":
      - /url: /dashboard/owner/products
      - img
      - text: Products
    - link "Cake Gallery":
      - /url: /dashboard/owner/gallery
      - img
      - text: Cake Gallery
    - link "Orders":
      - /url: /dashboard/owner/orders
      - img
      - text: Orders
    - link "Refunds":
      - /url: /dashboard/owner/refunds
      - img
      - text: Refunds
    - link "Custom Cakes":
      - /url: /dashboard/owner/custom-cakes
      - img
      - text: Custom Cakes
    - link "Delivery Slots":
      - /url: /dashboard/owner/delivery-slots
      - img
      - text: Delivery Slots
    - link "Storefront Website":
      - /url: /dashboard/owner/website
      - img
      - text: Storefront Website
    - link "Analytics":
      - /url: /dashboard/owner/analytics
      - img
      - text: Analytics
    - link "Sales Ledger":
      - /url: /dashboard/owner/sales-ledger
      - img
      - text: Sales Ledger
    - link "Sales Imports":
      - /url: /dashboard/owner/sales-imports
      - img
      - text: Sales Imports
    - link "External Orders":
      - /url: /dashboard/owner/external-orders
      - img
      - text: External Orders
    - link "Manual POS":
      - /url: /dashboard/owner/pos
      - img
      - text: Manual POS
    - link "Coupons":
      - /url: /dashboard/owner/coupons
      - img
      - text: Coupons
    - link "Customers":
      - /url: /dashboard/owner/customers
      - img
      - text: Customers
    - link "Store Inquiries":
      - /url: /dashboard/owner/inquiries
      - img
      - text: Store Inquiries
    - link "Reviews":
      - /url: /dashboard/owner/reviews
      - img
      - text: Reviews
    - link "Store Settings":
      - /url: /dashboard/owner/settings
      - img
      - text: Store Settings
    - link "Subscription":
      - /url: /dashboard/owner/subscription
      - img
      - text: Subscription
  - button "Give Feedback":
    - img
    - text: Give Feedback
  - paragraph: E2E Bakery Owner
  - paragraph: e2e-owner@e2e.cakestore.test
  - paragraph: "Shop ID: 1"
  - button "Sign Out":
    - img
    - text: Sign Out
- banner:
  - button "Go back to previous page":
    - img
  - link "ACTIVE 12 days left in subscription":
    - /url: /dashboard/owner/subscription
  - button "Open global search":
    - img
    - text: Search orders, cakes, customers... ⌘ K
  - button "Notifications":
    - img
  - button "Refresh dashboard data":
    - img
    - text: Refresh
  - text: "Bakery:"
  - button "Open"
  - button "Share Shop":
    - img
    - text: Share Shop
  - link "View Store":
    - /url: /shop/1
    - button "View Store":
      - img
      - text: View Store
      - img
- main:
  - img
  - text: Batch CSV Reconciliation
  - heading "External Sales & Refund CSV Import" [level=1]
  - paragraph: Upload, preview, validate, and confirm external platform sales or refund CSV batches into your unified ledger
  - button "External Sales Import"
  - button "External Refund Import"
  - img
  - paragraph: External Sales Import Mode
  - paragraph: Import historical or batch external sales from Zomato, Swiggy, WhatsApp, phone, or walk-in channels. Rows are validated and staged in preview before any ledger entries are committed.
  - heading "1. CSV Template" [level=2]
  - paragraph: "Required columns: external_reference, sale_date, gross_amount. Optional: discount_amount, tax_amount, delivery_charge, platform_fee_amount, gateway_fee_amount, collection_source, payment_method, collected_amount."
  - paragraph:
    - text: "Limits: UTF-8 CSV only, max"
    - strong: 5 MB
    - text: ", max"
    - strong: 2,000 data rows
    - text: .
  - button "Download Sales Template CSV":
    - img
    - text: Download Sales Template CSV
  - heading "2. Upload CSV for Preview" [level=2]
  - text: Source Channel
  - combobox "Source Channel":
    - option "ZOMATO" [selected]
    - option "SWIGGY"
    - option "WHATSAPP"
    - option "PHONE"
    - option "WALK_IN"
    - option "OTHER"
  - text: CSV File (.csv, max 5 MB)
  - button "CSV File (.csv, max 5 MB)"
  - button "Upload & Preview":
    - img
    - text: Upload & Preview
  - img
  - heading "Import History" [level=2]
  - paragraph: Review past sales and refund import batches and inspect row-level outcomes
  - button "Refresh History":
    - img
    - text: Refresh History
  - text: Import Type
  - combobox "Import Type":
    - option "All Types" [selected]
    - option "SALES"
    - option "REFUNDS"
  - text: Batch Status
  - combobox "Batch Status":
    - option "All Statuses" [selected]
    - option "PREVIEW"
    - option "CONFIRMING"
    - option "COMPLETED"
    - option "PARTIAL_SUCCESS"
    - option "FAILED"
    - option "EXPIRED"
  - text: Channel
  - combobox "Channel":
    - option "All Channels" [selected]
    - option "ZOMATO"
    - option "SWIGGY"
    - option "WHATSAPP"
    - option "PHONE"
    - option "WALK_IN"
    - option "OTHER"
  - text: From Date
  - textbox "From Date"
  - text: To Date
  - textbox "To Date"
  - button "Reset Filters"
  - img
  - heading "Failed to load import history" [level=3]
  - paragraph: "Failed to convert value of type 'java.lang.String' to required type 'java.lang.Long'; For input string: \"imports\""
  - button "Try Again":
    - img
    - text: Try Again
- alert
```

# Test source

```ts
  1   | import { test, expect } from '../fixtures/auth.fixture';
  2   | import { applyStaffSessionToPage, authenticateOwnerWithCredentials } from '../helpers/owner-auth';
  3   | import { E2E_API_URL, SYNTHETIC_SECOND_OWNER } from '../helpers/test-accounts';
  4   | 
  5   | test.describe('M5.9 External Sales & Refund CSV Imports + History E2E', () => {
  6   |   test('downloads templates, previews/confirms SALES & REFUNDS CSVs, inspects Import History, and enforces tenant isolation', async ({
  7   |     ownerAuth,
  8   |     browser,
  9   |     request,
  10  |   }) => {
  11  |     test.setTimeout(120_000);
  12  |     const { page } = ownerAuth;
  13  |     const uniq = Date.now().toString().slice(-6);
  14  |     const saleRef = `E2E-IMP-${uniq}`;
  15  |     const refundRef = `E2E-RFND-${uniq}`;
  16  | 
  17  |     await page.goto('/dashboard/owner/sales-imports');
  18  |     await expect(page.getByRole('heading', { name: /External Sales & Refund CSV Import/i })).toBeVisible();
  19  | 
  20  |     // 1. Download SALES template
  21  |     const salesTplPromise = page.waitForEvent('download');
  22  |     await page.getByRole('button', { name: /Download Sales Template CSV/i }).click();
  23  |     const salesTpl = await salesTplPromise;
  24  |     expect(salesTpl.suggestedFilename()).toBe('cakestore-external-sales-template.csv');
  25  | 
  26  |     // 2. Upload SALES CSV with 1 VALID + 1 INVALID row
  27  |     const salesCsv = [
  28  |       'external_reference,sale_date,gross_amount,collection_source,payment_method,collected_amount',
  29  |       `${saleRef},2026-12-20T12:00:00,800.00,ZOMATO,OTHER,800.00`,
  30  |       `E2E-BAD-${uniq},2026-12-20T12:05:00,-50.00,ZOMATO,OTHER,0.00`,
  31  |     ].join('\n');
  32  | 
  33  |     await page.locator('#csv-file-input').setInputFiles({
  34  |       name: `sales-${uniq}.csv`,
  35  |       mimeType: 'text/csv',
  36  |       buffer: Buffer.from(salesCsv, 'utf-8'),
  37  |     });
  38  |     await page.getByRole('button', { name: /Upload & Preview/i }).click();
  39  | 
  40  |     await expect(page.getByText(/Preview Batch #/i)).toBeVisible();
  41  |     await expect(page.getByText(saleRef)).toBeVisible();
  42  | 
  43  |     // Confirm SALES batch -> PARTIAL_SUCCESS
  44  |     const confirmSalesWait = page.waitForResponse(
  45  |       (res) => res.url().includes('/api/owner/sales-ledger/imports/') && res.url().endsWith('/confirm')
  46  |     );
  47  |     await page.getByRole('button', { name: /Confirm Sales Import \(1 Valid\)/i }).click();
  48  |     const confirmSalesRes = await confirmSalesWait;
  49  |     expect(confirmSalesRes.status()).toBe(200);
  50  |     const salesBatch = (await confirmSalesRes.json()) as { batchId: number; status: string };
  51  |     expect(salesBatch.status).toBe('PARTIAL_SUCCESS');
  52  | 
  53  |     await expect(page.getByText(new RegExp(`Import Result — Batch #${salesBatch.batchId}`))).toBeVisible();
  54  | 
  55  |     // Open batch from confirmation result
  56  |     await page.getByRole('button', { name: new RegExp(`Inspect Batch #${salesBatch.batchId} in History`) }).click();
  57  |     await expect(page.getByText(`Import Batch #${salesBatch.batchId}`)).toBeVisible();
  58  |     await page.getByRole('button', { name: 'Close' }).first().click();
  59  | 
  60  |     // 3. Switch to REFUNDS mode & download template
  61  |     await page.getByRole('button', { name: /External Refund Import/i }).click();
  62  |     const refundTplPromise = page.waitForEvent('download');
  63  |     await page.getByRole('button', { name: /Download Refunds Template CSV/i }).click();
  64  |     const refundTpl = await refundTplPromise;
  65  |     expect(refundTpl.suggestedFilename()).toBe('cakestore-external-refunds-template.csv');
  66  | 
  67  |     // Upload REFUNDS CSV (1 valid refund + 1 over-limit refund)
  68  |     const refundCsv = [
  69  |       'external_reference,external_refund_reference,refund_amount,refunded_at,refund_payment_method,reason',
  70  |       `${saleRef},${refundRef},250.00,2026-12-21T10:00:00,UPI,Damaged box`,
  71  |       `${saleRef},E2E-OVER-${uniq},900.00,2026-12-21T10:05:00,UPI,Over limit`,
  72  |     ].join('\n');
  73  | 
  74  |     await page.locator('#csv-file-input').setInputFiles({
  75  |       name: `refunds-${uniq}.csv`,
  76  |       mimeType: 'text/csv',
  77  |       buffer: Buffer.from(refundCsv, 'utf-8'),
  78  |     });
  79  |     await page.getByRole('button', { name: /Upload & Preview/i }).click();
  80  |     await expect(page.getByText(refundRef)).toBeVisible();
  81  | 
  82  |     await page.getByRole('button', { name: /Confirm Refund Import/i }).click();
  83  |     await expect(page.getByText(/Import Result — Batch #/i)).toBeVisible();
  84  | 
  85  |     // 4. Reload & verify Import History persists + filters work
  86  |     await page.reload();
> 87  |     await expect(page.getByText(`#${salesBatch.batchId}`)).toBeVisible();
      |                                                            ^ Error: expect(locator).toBeVisible() failed
  88  |     await page.locator('#history-type').selectOption('REFUNDS');
  89  |     await expect(page.getByText(`refunds-${uniq}.csv`)).toBeVisible();
  90  | 
  91  |     // 5. Tenant isolation: Owner B cannot access Owner A's batch
  92  |     const owner2Session = await authenticateOwnerWithCredentials(
  93  |       request,
  94  |       SYNTHETIC_SECOND_OWNER.email,
  95  |       SYNTHETIC_SECOND_OWNER.password
  96  |     );
  97  |     const crossRes = await request.get(`${E2E_API_URL}/api/owner/sales-ledger/imports/${salesBatch.batchId}`, {
  98  |       headers: { Authorization: `Bearer ${owner2Session.token}` },
  99  |     });
  100 |     expect(crossRes.status()).toBe(404);
  101 | 
  102 |     const ctx2 = await browser.newContext();
  103 |     const page2 = await ctx2.newPage();
  104 |     try {
  105 |       await applyStaffSessionToPage(page2, owner2Session);
  106 |       await page2.goto('/dashboard/owner/sales-imports');
  107 |       await expect(page2.getByRole('heading', { name: 'Import History' })).toBeVisible();
  108 |       await expect(page2.getByText(`sales-${uniq}.csv`)).toHaveCount(0);
  109 |     } finally {
  110 |       await ctx2.close();
  111 |     }
  112 |   });
  113 | });
  114 | 
```