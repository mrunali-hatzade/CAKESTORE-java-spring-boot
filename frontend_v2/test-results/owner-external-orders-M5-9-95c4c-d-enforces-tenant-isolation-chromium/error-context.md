# Instructions

- Following Playwright test failed.
- Explain why, be concise, respect Playwright best practices.
- Provide a snippet of code with the fix, if possible.

# Test info

- Name: owner-external-orders.spec.ts >> M5.9 Manual External Orders E2E >> creates QUICK_TOTAL, ITEMIZED_CUSTOM, ITEMIZED_CATALOG orders, filters list, updates prep status, and enforces tenant isolation
- Location: e2e\specs\owner-external-orders.spec.ts:12:3

# Error details

```
Error: expect(locator).toContainText(expected) failed

Locator: getByRole('alert')
Expected pattern: /Gross amount must be greater than zero/i
Error: strict mode violation: getByRole('alert') resolved to 2 elements:
    1) <div role="alert" class="p-4 rounded-2xl bg-rose-50 border border-rose-200 text-rose-800 text-xs font-medium">Gross amount must be greater than zero for Summar…</div> aka getByText('Gross amount must be greater')
    2) <div role="alert" aria-live="assertive" id="__next-route-announcer__"></div> aka locator('[id="__next-route-announcer__"]')

Call log:
  - Expect "toContainText" getByRole('alert') with timeout 15000ms
  - waiting for getByRole('alert')

```

# Page snapshot

```yaml
- generic [ref=f1e1]:
  - generic [ref=f1e2]:
    - complementary [ref=f1e3]:
      - link "E2E Artisan Bakery Verified" [ref=f1e5] [cursor=pointer]:
        - /url: /dashboard/owner
        - generic [ref=f1e12]:
          - generic "E2E Artisan Bakery" [ref=f1e13]
          - generic [ref=f1e14]: Verified
      - navigation [ref=f1e19]:
        - link "Overview" [ref=f1e20] [cursor=pointer]:
          - /url: /dashboard/owner
        - link "Products" [ref=f1e28] [cursor=pointer]:
          - /url: /dashboard/owner/products
        - link "Cake Gallery" [ref=f1e34] [cursor=pointer]:
          - /url: /dashboard/owner/gallery
        - link "Orders" [ref=f1e42] [cursor=pointer]:
          - /url: /dashboard/owner/orders
        - link "Refunds" [ref=f1e48] [cursor=pointer]:
          - /url: /dashboard/owner/refunds
        - link "Custom Cakes" [ref=f1e54] [cursor=pointer]:
          - /url: /dashboard/owner/custom-cakes
        - link "Delivery Slots" [ref=f1e59] [cursor=pointer]:
          - /url: /dashboard/owner/delivery-slots
        - link "Storefront Website" [ref=f1e64] [cursor=pointer]:
          - /url: /dashboard/owner/website
        - link "Analytics" [ref=f1e70] [cursor=pointer]:
          - /url: /dashboard/owner/analytics
        - link "Sales Ledger" [ref=f1e75] [cursor=pointer]:
          - /url: /dashboard/owner/sales-ledger
        - link "Sales Imports" [ref=f1e80] [cursor=pointer]:
          - /url: /dashboard/owner/sales-imports
        - link "External Orders" [ref=f1e86] [cursor=pointer]:
          - /url: /dashboard/owner/external-orders
        - link "Manual POS" [ref=f1e92] [cursor=pointer]:
          - /url: /dashboard/owner/pos
        - link "Coupons" [ref=f1e97] [cursor=pointer]:
          - /url: /dashboard/owner/coupons
        - link "Customers" [ref=f1e103] [cursor=pointer]:
          - /url: /dashboard/owner/customers
        - link "Store Inquiries" [ref=f1e111] [cursor=pointer]:
          - /url: /dashboard/owner/inquiries
        - link "Reviews" [ref=f1e118] [cursor=pointer]:
          - /url: /dashboard/owner/reviews
        - link "Store Settings" [ref=f1e123] [cursor=pointer]:
          - /url: /dashboard/owner/settings
        - link "Subscription" [ref=f1e129] [cursor=pointer]:
          - /url: /dashboard/owner/subscription
      - generic [ref=f1e134]:
        - button "Give Feedback" [ref=f1e135] [cursor=pointer]
        - generic [ref=f1e139]:
          - paragraph [ref=f1e140]: E2E Bakery Owner
          - paragraph [ref=f1e141]: e2e-owner@e2e.cakestore.test
          - paragraph [ref=f1e142]: "Shop ID: 1"
        - button "Sign Out" [ref=f1e143] [cursor=pointer]
    - generic [ref=f1e147]:
      - banner [ref=f1e148]:
        - generic [ref=f1e149]:
          - button "Go back to previous page" [ref=f1e150] [cursor=pointer]
          - link "ACTIVE 12 days left in subscription" [ref=f1e153] [cursor=pointer]:
            - /url: /dashboard/owner/subscription
            - generic [ref=f1e154]: ACTIVE
            - generic [ref=f1e155]: 12 days left in subscription
        - button "Open global search" [ref=f1e157] [cursor=pointer]:
          - generic [ref=f1e158]: Search orders, cakes, customers...
          - generic [ref=f1e163]:
            - generic [ref=f1e164]: ⌘
            - text: K
        - generic [ref=f1e165]:
          - button "Notifications" [ref=f1e167] [cursor=pointer]
          - button "Refresh dashboard data" [ref=f1e171] [cursor=pointer]:
            - generic [ref=f1e177]: Refresh
          - generic [ref=f1e178]:
            - generic [ref=f1e179]: "Bakery:"
            - button "Open" [ref=f1e180] [cursor=pointer]
          - button "Share Shop" [ref=f1e183] [cursor=pointer]
          - link [ref=f1e187] [cursor=pointer]:
            - /url: /shop/1
            - button "View Store" [ref=f1e188]
      - main [ref=f1e199]:
        - generic [ref=f1e202]:
          - generic [ref=f1e203]:
            - generic [ref=f1e204]:
              - generic [ref=f1e205]: External Channels & Kitchen Prep
              - heading "Manual External Orders" [level=1] [ref=f1e210]
              - paragraph [ref=f1e211]: Record Zomato, Swiggy, WhatsApp, phone, or walk-in external orders into the unified sales ledger
            - generic [ref=f1e212]:
              - button "Orders & Prep (0)" [ref=f1e213] [cursor=pointer]
              - button "New External Order" [ref=f1e214] [cursor=pointer]
          - generic [ref=f1e217]:
            - alert [ref=f1e218]: Gross amount must be greater than zero for Summary / Quick Total orders.
            - generic [ref=f1e219]:
              - heading "1. Channel & Entry Mode" [level=2] [ref=f1e220]
              - generic [ref=f1e221]:
                - generic [ref=f1e222]:
                  - generic [ref=f1e223]: Source Channel
                  - combobox "Source Channel" [ref=f1e224]:
                    - option "ZOMATO" [selected]
                    - option "SWIGGY"
                    - option "WHATSAPP"
                    - option "PHONE"
                    - option "WALK_IN"
                    - option "OTHER"
                - generic [ref=f1e225]:
                  - generic [ref=f1e226]: Order Entry Mode
                  - combobox "Order Entry Mode" [ref=f1e227]:
                    - option "Summary / Quick Total (QUICK_TOTAL)" [selected]
                    - option "Catalog Items (ITEMIZED_CATALOG)"
                    - option "Custom Items (ITEMIZED_CUSTOM)"
                - generic [ref=f1e228]:
                  - generic [ref=f1e229]: External Reference (Optional)
                  - textbox "External Reference (Optional)" [ref=f1e230]:
                    - /placeholder: e.g. ZOM-987654
              - generic [ref=f1e231]:
                - generic [ref=f1e232]:
                  - generic [ref=f1e233]: Customer Name
                  - textbox "Customer Name" [ref=f1e234]
                - generic [ref=f1e235]:
                  - generic [ref=f1e236]: Customer Phone
                  - textbox "Customer Phone" [ref=f1e237]
                - generic [ref=f1e238]:
                  - generic [ref=f1e239]: Fulfillment Type
                  - textbox "Fulfillment Type" [ref=f1e240]:
                    - /placeholder: e.g. DELIVERY / PICKUP
                - generic [ref=f1e241]:
                  - generic [ref=f1e242]: Order Notes
                  - textbox "Order Notes" [ref=f1e243]
            - generic [ref=f1e244]:
              - heading "2. Summary Amounts" [level=2] [ref=f1e246]
              - generic [ref=f1e248]:
                - generic [ref=f1e249]: Gross Amount (₹) *
                - spinbutton "Gross Amount (₹) *" [ref=f1e250]
              - generic [ref=f1e251]:
                - generic [ref=f1e252]:
                  - generic [ref=f1e253]: Order Discount (₹)
                  - spinbutton "Order Discount (₹)" [ref=f1e254]: "0"
                - generic [ref=f1e255]:
                  - generic [ref=f1e256]: Delivery Charge (₹)
                  - spinbutton "Delivery Charge (₹)" [ref=f1e257]: "0"
                - generic [ref=f1e258]:
                  - generic [ref=f1e259]: Tax Amount (₹)
                  - spinbutton "Tax Amount (₹)" [ref=f1e260]
                - generic [ref=f1e261]:
                  - generic [ref=f1e262]: Platform Fee (₹)
                  - spinbutton "Platform Fee (₹)" [ref=f1e263]: "0"
                - generic [ref=f1e264]:
                  - generic [ref=f1e265]: Gateway Fee (₹)
                  - spinbutton "Gateway Fee (₹)" [ref=f1e266]: "0"
            - generic [ref=f1e267]:
              - generic [ref=f1e268]:
                - generic [ref=f1e269]:
                  - heading "3. Payment Collections" [level=2] [ref=f1e270]
                  - paragraph [ref=f1e271]: Collection Source (who collected) and Payment Method (how paid) are tracked independently
                - button "Add Split Collection" [ref=f1e272] [cursor=pointer]
              - generic [ref=f1e275]:
                - generic [ref=f1e276]:
                  - generic [ref=f1e277]: Collection Source
                  - combobox "Collection Source" [ref=f1e278]:
                    - option "BAKERY_DIRECT"
                    - option "ZOMATO" [selected]
                    - option "SWIGGY"
                    - option "ONLINE_GATEWAY"
                    - option "AGGREGATOR"
                    - option "OTHER_AGGREGATOR"
                - generic [ref=f1e279]:
                  - generic [ref=f1e280]: Payment Method
                  - combobox "Payment Method" [ref=f1e281]:
                    - option "CASH"
                    - option "UPI"
                    - option "CARD"
                    - option "OTHER" [selected]
                - generic [ref=f1e282]:
                  - generic [ref=f1e283]: Amount (₹)
                  - spinbutton "Amount (₹)" [ref=f1e284]
                - generic [ref=f1e285]:
                  - generic [ref=f1e286]: Payment Reference
                  - textbox "Payment Reference" [ref=f1e287]
            - button "Record External Order" [active] [ref=f1e289] [cursor=pointer]
  - alert [ref=f1e290]
```

# Test source

```ts
  1   | import { test, expect } from '../fixtures/auth.fixture';
  2   | import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';
  3   | import { applyStaffSessionToPage, authenticateOwnerWithCredentials } from '../helpers/owner-auth';
  4   | import { E2E_API_URL, SYNTHETIC_SECOND_OWNER } from '../helpers/test-accounts';
  5   | 
  6   | test.describe('M5.9 Manual External Orders E2E', () => {
  7   |   test('unauthenticated user is redirected to login', async ({ page }) => {
  8   |     await page.goto('/dashboard/owner/external-orders');
  9   |     await expect(page).toHaveURL(/\/login/);
  10  |   });
  11  | 
  12  |   test('creates QUICK_TOTAL, ITEMIZED_CUSTOM, ITEMIZED_CATALOG orders, filters list, updates prep status, and enforces tenant isolation', async ({
  13  |     ownerAuth,
  14  |     browser,
  15  |     request,
  16  |   }) => {
  17  |     test.setTimeout(120_000);
  18  |     await ensureE2eCatalogSeeded(request);
  19  |     const { page, session } = ownerAuth;
  20  |     const uniqueSuffix = Date.now().toString().slice(-6);
  21  | 
  22  |     await page.goto('/dashboard/owner/external-orders');
  23  |     await expect(page.getByRole('heading', { name: 'Manual External Orders' })).toBeVisible();
  24  | 
  25  |     // Switch to New External Order tab
  26  |     await page.getByRole('button', { name: /New External Order/i }).click();
  27  | 
  28  |     // 1. Validation check on QUICK_TOTAL
  29  |     await page.getByRole('button', { name: /Record External Order/i }).click();
> 30  |     await expect(page.getByRole('alert')).toContainText(/Gross amount must be greater than zero/i);
      |                                           ^ Error: expect(locator).toContainText(expected) failed
  31  | 
  32  |     // 2. Create QUICK_TOTAL with independent collectionSource=BAKERY_DIRECT & paymentMethod=UPI
  33  |     const quickRef = `E2E-QT-${uniqueSuffix}`;
  34  |     await page.locator('#external-ref').fill(quickRef);
  35  |     await page.locator('#customer-name').fill('E2E Quick Guest');
  36  |     await page.locator('#gross-amount').fill('650');
  37  |     await page.locator('#col-source-0').selectOption('BAKERY_DIRECT');
  38  |     await page.locator('#col-method-0').selectOption('UPI');
  39  |     await page.locator('#col-amount-0').fill('650');
  40  | 
  41  |     const qtWait = page.waitForResponse(
  42  |       (res) => res.url().includes('/api/owner/sales-ledger/external-orders') && res.request().method() === 'POST'
  43  |     );
  44  |     await page.getByRole('button', { name: /Record External Order/i }).click();
  45  |     const qtRes = await qtWait;
  46  |     expect(qtRes.status()).toBe(201);
  47  |     const qtBody = (await qtRes.json()) as { salesEntryId: number; customerPayable: number };
  48  |     expect(qtBody.customerPayable).toBe(650);
  49  |     await expect(page.getByText(new RegExp(`External Order #${qtBody.salesEntryId} Recorded`))).toBeVisible();
  50  | 
  51  |     // 3. Create ITEMIZED_CUSTOM
  52  |     const customRef = `E2E-CUST-${uniqueSuffix}`;
  53  |     await page.locator('#external-ref').fill(customRef);
  54  |     await page.locator('#order-entry-mode').selectOption('ITEMIZED_CUSTOM');
  55  |     await page.getByLabel('Custom Item Name').fill('Custom Mango Tart');
  56  |     await page.getByLabel('Custom Unit Price').fill('320');
  57  |     await page.locator('#col-amount-0').fill('320');
  58  |     const custWait = page.waitForResponse(
  59  |       (res) => res.url().includes('/api/owner/sales-ledger/external-orders') && res.request().method() === 'POST'
  60  |     );
  61  |     await page.getByRole('button', { name: /Record External Order/i }).click();
  62  |     const custRes = await custWait;
  63  |     expect(custRes.status()).toBe(201);
  64  | 
  65  |     // 4. Create ITEMIZED_CATALOG
  66  |     const catRef = `E2E-CAT-${uniqueSuffix}`;
  67  |     await page.locator('#external-ref').fill(catRef);
  68  |     await page.locator('#order-entry-mode').selectOption('ITEMIZED_CATALOG');
  69  |     await page.getByRole('button', { name: /Add Catalog Item/i }).click();
  70  |     await page.locator('#col-amount-0').fill('0');
  71  |     const catWait = page.waitForResponse(
  72  |       (res) => res.url().includes('/api/owner/sales-ledger/external-orders') && res.request().method() === 'POST'
  73  |     );
  74  |     await page.getByRole('button', { name: /Record External Order/i }).click();
  75  |     const catRes = await catWait;
  76  |     expect(catRes.status()).toBe(201);
  77  | 
  78  |     // 5. Switch to Orders & Prep tab, filter, open details, and update prep status
  79  |     await page.getByRole('button', { name: /Orders & Prep/i }).click();
  80  |     await expect(page.getByText(quickRef)).toBeVisible();
  81  | 
  82  |     await page.locator('#filter-channel').selectOption('ZOMATO');
  83  |     await page.locator('#filter-prep').selectOption('NEW');
  84  |     await expect(page.getByText(quickRef)).toBeVisible();
  85  | 
  86  |     const row = page.locator('tr', { hasText: quickRef });
  87  |     await row.getByRole('button', { name: /Details/i }).click();
  88  |     await expect(page.getByText(`External Order #${qtBody.salesEntryId}`)).toBeVisible();
  89  | 
  90  |     await page.getByRole('button', { name: /Mark as ACCEPTED/i }).click();
  91  |     await expect(page.getByRole('button', { name: /Mark as PREPARING/i })).toBeVisible();
  92  | 
  93  |     // 6. Tenant isolation: Owner B cannot access Owner A's order
  94  |     const owner2Session = await authenticateOwnerWithCredentials(
  95  |       request,
  96  |       SYNTHETIC_SECOND_OWNER.email,
  97  |       SYNTHETIC_SECOND_OWNER.password
  98  |     );
  99  |     const crossRes = await request.get(`${E2E_API_URL}/api/owner/sales-ledger/external-orders/${qtBody.salesEntryId}`, {
  100 |       headers: { Authorization: `Bearer ${owner2Session.token}` },
  101 |     });
  102 |     expect(crossRes.status()).toBe(404);
  103 | 
  104 |     const ctx2 = await browser.newContext();
  105 |     const page2 = await ctx2.newPage();
  106 |     try {
  107 |       await applyStaffSessionToPage(page2, owner2Session);
  108 |       await page2.goto('/dashboard/owner/external-orders');
  109 |       await expect(page2.getByRole('heading', { name: 'Manual External Orders' })).toBeVisible();
  110 |       await expect(page2.getByText(quickRef)).toHaveCount(0);
  111 |     } finally {
  112 |       await ctx2.close();
  113 |     }
  114 | 
  115 |     // Also verify Owner A token works on direct GET
  116 |     const ownGet = await request.get(`${E2E_API_URL}/api/owner/sales-ledger/external-orders/${qtBody.salesEntryId}`, {
  117 |       headers: { Authorization: `Bearer ${session.token}` },
  118 |     });
  119 |     expect(ownGet.status()).toBe(200);
  120 |   });
  121 | });
  122 | 
```