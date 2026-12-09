# Instructions

- Following Playwright test failed.
- Explain why, be concise, respect Playwright best practices.
- Provide a snippet of code with the fix, if possible.

# Test info

- Name: owner-refunds.spec.ts >> R-03.4.6 Owner Refund Review & Offline Dispatch >> approves customer refund, records manual UPI offline dispatch, persists SETTLED, and updates customer tracking
- Location: e2e\specs\owner-refunds.spec.ts:6:3

# Error details

```
Error: expect(received).toBe(expected) // Object.is equality

Expected: true
Received: false
```

# Page snapshot

```yaml
- generic [active] [ref=e1]:
  - generic [ref=e2]:
    - generic [ref=e3]:
      - link "CakeStore Artisanal Bakery Network" [ref=e7] [cursor=pointer]:
        - /url: /
        - generic [ref=e12]:
          - generic [ref=e13]: CakeStore
          - text: Artisanal Bakery Network
      - generic [ref=e14]:
        - generic [ref=e15]: Dedicated Portal for Bakery Owners
        - heading "Your Bakery, Digitally Empowered." [level=1] [ref=e19]
        - paragraph [ref=e20]: Manage your kitchen orders, publish artisanal cake menus, track deliveries, and accept direct customer payments with zero commission.
        - generic [ref=e21]:
          - generic [ref=e22]: 0% commission on orders — keep 100% of your earnings
          - generic [ref=e28]: Real-time kitchen order ticketing & WhatsApp alerts
          - generic [ref=e34]: Custom cake inquiry management & flexible delivery slots
      - generic [ref=e40]:
        - generic [ref=e41]: Secure 256-bit encrypted login
        - generic [ref=e46]: 4 Verified Home Bakers
    - generic [ref=e48]:
      - generic [ref=e49]:
        - heading "Welcome Back" [level=2] [ref=e50]
        - paragraph [ref=e51]: Enter your credentials to access your bakery dashboard
      - generic [ref=e52]:
        - generic [ref=e53]:
          - generic [ref=e54]: Email address or mobile number *
          - textbox "e.g. 9876543210 or owner@bakery.com" [ref=e59]
        - generic [ref=e60]:
          - generic [ref=e61]:
            - generic [ref=e62]: Password *
            - link "Forgot password?" [ref=e63] [cursor=pointer]:
              - /url: /forgot-password
          - generic [ref=e64]:
            - textbox "••••••••" [ref=e68]
            - button [ref=e69] [cursor=pointer]
        - button "Sign In to Dashboard" [ref=e73] [cursor=pointer]
      - generic [ref=e77]:
        - paragraph [ref=e78]: Don't have an online bakery on CakeStore yet?
        - link "Register Your Bakery" [ref=e79] [cursor=pointer]:
          - /url: /onboarding
  - alert [ref=e83]
```

# Test source

```ts
  1   | import { test, expect } from '../fixtures/auth.fixture';
  2   | import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';
  3   | import { E2E_API_URL } from '../helpers/test-accounts';
  4   | 
  5   | test.describe('R-03.4.6 Owner Refund Review & Offline Dispatch', () => {
  6   |   test('approves customer refund, records manual UPI offline dispatch, persists SETTLED, and updates customer tracking', async ({
  7   |     customerAuth,
  8   |     ownerAuth,
  9   |     request,
  10  |   }) => {
  11  |     test.setTimeout(90_000);
  12  |     const seed = await ensureE2eCatalogSeeded(request);
  13  |     const futureDate = new Date(Date.now() + 3 * 86400_000).toISOString().slice(0, 10);
  14  | 
  15  |     // Setup: paid COD order + customer MANUAL_UPI refund request
  16  |     const orderRes = await request.post(`${E2E_API_URL}/api/storefront/shops/${seed.shopId}/orders`, {
  17  |       headers: { Authorization: `Bearer ${customerAuth.session.token}` },
  18  |       data: {
  19  |         customerName: 'Owner Refund Buyer',
  20  |         customerPhone: customerAuth.session.phone,
  21  |         customerEmail: 'e2e-own-ref@e2e.cakestore.test',
  22  |         fulfillmentMethod: 'SELF_PICKUP',
  23  |         deliveryDate: futureDate,
  24  |         paymentMethod: 'COD',
  25  |         items: [{ productId: seed.truffleProductId, quantity: 1 }],
  26  |       },
  27  |     });
  28  |     expect(orderRes.ok()).toBe(true);
  29  |     const order = (await orderRes.json()) as { id: number; orderNumber: string };
  30  | 
  31  |     await request.patch(`${E2E_API_URL}/api/owner/orders/${order.id}/payment-status`, {
  32  |       headers: { Authorization: `Bearer ${ownerAuth.session.token}` },
  33  |       data: { paymentStatus: 'PAID', paymentNote: 'CASH_COLLECTED' },
  34  |     });
  35  | 
  36  |     const refRes = await request.post(
  37  |       `${E2E_API_URL}/api/storefront/orders/${order.orderNumber}/refund-request`,
  38  |       {
  39  |         headers: { Authorization: `Bearer ${customerAuth.session.token}` },
  40  |         data: {
  41  |           requestedAmount: 200,
  42  |           refundMethod: 'MANUAL_UPI',
  43  |           reason: 'Box crushed during pickup',
  44  |           idempotencyKey: `e2e-own-ref-${Date.now()}`,
  45  |         },
  46  |       }
  47  |     );
> 48  |     expect(refRes.ok()).toBe(true);
      |                         ^ Error: expect(received).toBe(expected) // Object.is equality
  49  | 
  50  |     const { page } = ownerAuth;
  51  |     await page.goto('/dashboard/owner/refunds');
  52  | 
  53  |     const searchInput = page.getByPlaceholder(/Search/i).first();
  54  |     await searchInput.fill(order.orderNumber);
  55  |     await expect(page.getByText(order.orderNumber).first()).toBeVisible();
  56  | 
  57  |     // Open RefundDetailsModal
  58  |     await page.getByText(order.orderNumber).first().click();
  59  |     await expect(page.getByText('₹200.00').first()).toBeVisible();
  60  |     await expect(page.getByText('Box crushed during pickup').first()).toBeVisible();
  61  | 
  62  |     // Approve Request
  63  |     await page.getByRole('button', { name: /Approve Request/i }).click();
  64  |     await expect(page.getByText('Approve Refund Request')).toBeVisible();
  65  |     await page.getByRole('button', { name: 'Approve Refund' }).click();
  66  |     await expect(page.getByText(/APPROVED/i).first()).toBeVisible();
  67  | 
  68  |     // Reload and confirm APPROVED persisted
  69  |     await page.reload();
  70  |     await page.getByPlaceholder(/Search/i).first().fill(order.orderNumber);
  71  |     await page.getByText(order.orderNumber).first().click();
  72  | 
  73  |     // Record Offline Disbursement (MANUAL_UPI) with synthetic UTR reference
  74  |     await page
  75  |       .getByLabel(/External Reference \/ Receipt or UPI UTR/i)
  76  |       .fill('UTR-E2E-998811');
  77  |     await page.getByRole('button', { name: /Record Offline Disbursement/i }).click();
  78  |     await page.getByRole('button', { name: 'Confirm & Record Settled' }).click();
  79  | 
  80  |     await expect(page.getByText(/SETTLED/i).first()).toBeVisible();
  81  |     await expect(page.getByRole('button', { name: /Record Offline Disbursement/i })).toHaveCount(0);
  82  | 
  83  |     // Customer sees SETTLED and updated remaining balance (₹350.00)
  84  |     await customerAuth.page.goto(`/orders/${order.orderNumber}`);
  85  |     await expect(customerAuth.page.getByText(/SETTLED/i).first()).toBeVisible();
  86  |     await expect(customerAuth.page.getByText('₹350.00').first()).toBeVisible();
  87  |   });
  88  | 
  89  |   test('validates rejection reason before rejecting a refund request', async ({
  90  |     customerAuth,
  91  |     ownerAuth,
  92  |     request,
  93  |   }) => {
  94  |     test.setTimeout(90_000);
  95  |     const seed = await ensureE2eCatalogSeeded(request);
  96  |     const futureDate = new Date(Date.now() + 3 * 86400_000).toISOString().slice(0, 10);
  97  | 
  98  |     const orderRes = await request.post(`${E2E_API_URL}/api/storefront/shops/${seed.shopId}/orders`, {
  99  |       headers: { Authorization: `Bearer ${customerAuth.session.token}` },
  100 |       data: {
  101 |         customerName: 'Owner Reject Buyer',
  102 |         customerPhone: customerAuth.session.phone,
  103 |         customerEmail: 'e2e-own-rej@e2e.cakestore.test',
  104 |         fulfillmentMethod: 'SELF_PICKUP',
  105 |         deliveryDate: futureDate,
  106 |         paymentMethod: 'COD',
  107 |         items: [{ productId: seed.truffleProductId, quantity: 1 }],
  108 |       },
  109 |     });
  110 |     expect(orderRes.ok()).toBe(true);
  111 |     const order = (await orderRes.json()) as { id: number; orderNumber: string };
  112 | 
  113 |     await request.patch(`${E2E_API_URL}/api/owner/orders/${order.id}/payment-status`, {
  114 |       headers: { Authorization: `Bearer ${ownerAuth.session.token}` },
  115 |       data: { paymentStatus: 'PAID', paymentNote: 'CASH_COLLECTED' },
  116 |     });
  117 | 
  118 |     await request.post(
  119 |       `${E2E_API_URL}/api/storefront/orders/${order.orderNumber}/refund-request`,
  120 |       {
  121 |         headers: { Authorization: `Bearer ${customerAuth.session.token}` },
  122 |         data: {
  123 |           requestedAmount: 150,
  124 |           refundMethod: 'CASH',
  125 |           reason: 'Changed mind after pickup',
  126 |           idempotencyKey: `e2e-own-rej-${Date.now()}`,
  127 |         },
  128 |       }
  129 |     );
  130 | 
  131 |     const { page } = ownerAuth;
  132 |     await page.goto('/dashboard/owner/refunds');
  133 |     await page.getByPlaceholder(/Search/i).first().fill(order.orderNumber);
  134 |     await page.getByText(order.orderNumber).first().click();
  135 | 
  136 |     await page.getByRole('button', { name: /^Reject$/i }).click();
  137 |     const reasonInput = page.getByLabel(/Rejection Reason/i);
  138 |     await reasonInput.fill('No');
  139 |     await page.getByRole('button', { name: /Confirm Rejection/i }).click();
  140 |     // Modal stays open when reason is too short
  141 |     await expect(page.getByRole('button', { name: /Confirm Rejection/i })).toBeVisible();
  142 | 
  143 |     await reasonInput.fill('Item already consumed cleanly');
  144 |     await page.getByRole('button', { name: /Confirm Rejection/i }).click();
  145 |     await expect(page.getByText(/REJECTED/i).first()).toBeVisible();
  146 | 
  147 |     await page.reload();
  148 |     await page.getByPlaceholder(/Search/i).first().fill(order.orderNumber);
```