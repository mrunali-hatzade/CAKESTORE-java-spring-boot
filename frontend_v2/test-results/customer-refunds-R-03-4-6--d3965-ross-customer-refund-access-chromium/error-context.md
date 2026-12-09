# Instructions

- Following Playwright test failed.
- Explain why, be concise, respect Playwright best practices.
- Provide a snippet of code with the fix, if possible.

# Test info

- Name: customer-refunds.spec.ts >> R-03.4.6 Customer Refund Request, Tracking & Access Isolation >> reflects REJECTED status with reason and blocks cross-customer refund access
- Location: e2e\specs\customer-refunds.spec.ts:96:3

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
  38  |       headers: { Authorization: `Bearer ${customerAuth.session.token}` },
  39  |       data: {
  40  |         customerName: 'Paid Refund Buyer',
  41  |         customerPhone: customerAuth.session.phone,
  42  |         customerEmail: 'e2e-paid-ref@e2e.cakestore.test',
  43  |         fulfillmentMethod: 'SELF_PICKUP',
  44  |         deliveryDate: futureDate,
  45  |         paymentMethod: 'COD',
  46  |         items: [{ productId: seed.truffleProductId, quantity: 1 }],
  47  |       },
  48  |     });
  49  |     expect(paidRes.ok()).toBe(true);
  50  |     const paidOrder = (await paidRes.json()) as { id: number; orderNumber: string };
  51  | 
  52  |     const markPaidRes = await request.patch(
  53  |       `${E2E_API_URL}/api/owner/orders/${paidOrder.id}/payment-status`,
  54  |       {
  55  |         headers: { Authorization: `Bearer ${ownerAuth.session.token}` },
  56  |         data: { paymentStatus: 'PAID', paymentNote: 'CASH_COLLECTED' },
  57  |       }
  58  |     );
  59  |     expect(markPaidRes.ok()).toBe(true);
  60  | 
  61  |     const { page } = customerAuth;
  62  |     await page.goto(`/orders/${paidOrder.orderNumber}`);
  63  |     await expect(page.getByText('Eligible for Refund Request')).toBeVisible();
  64  |     await expect(page.getByText('₹550.00').first()).toBeVisible();
  65  | 
  66  |     await page.getByRole('button', { name: /Request Refund/i }).click();
  67  | 
  68  |     // Validation: amount > capacity blocked
  69  |     const amountInput = page.getByLabel(/Refund Amount/i);
  70  |     await amountInput.fill('700');
  71  |     await page.getByLabel(/Reason for Refund/i).fill('Damaged cake');
  72  |     await page.getByRole('button', { name: /Review & Submit/i }).click();
  73  |     await expect(page.getByText('Confirm Refund Request')).toHaveCount(0);
  74  | 
  75  |     // Validation: short reason blocked
  76  |     await amountInput.fill('250');
  77  |     await page.getByLabel(/Reason for Refund/i).fill('ab');
  78  |     await page.getByRole('button', { name: /Review & Submit/i }).click();
  79  |     await expect(page.getByText('Confirm Refund Request')).toHaveCount(0);
  80  | 
  81  |     // Valid partial refund request submission
  82  |     await page.getByLabel(/Reason for Refund/i).fill('Icing melted in transit');
  83  |     await page.getByRole('button', { name: /Review & Submit/i }).click();
  84  |     await expect(page.getByText('Confirm Refund Request')).toBeVisible();
  85  |     await page.getByRole('button', { name: 'Submit Request' }).click();
  86  | 
  87  |     await expect(page.getByText(/REQUESTED/i).first()).toBeVisible();
  88  |     await expect(page.getByText('Icing melted in transit').first()).toBeVisible();
  89  | 
  90  |     // Reload preserves persisted refund request
  91  |     await page.reload();
  92  |     await expect(page.getByText(/REQUESTED/i).first()).toBeVisible();
  93  |     await expect(page.getByText('Icing melted in transit').first()).toBeVisible();
  94  |   });
  95  | 
  96  |   test('reflects REJECTED status with reason and blocks cross-customer refund access', async ({
  97  |     customerAuth,
  98  |     ownerAuth,
  99  |     request,
  100 |   }) => {
  101 |     test.setTimeout(90_000);
  102 |     const seed = await ensureE2eCatalogSeeded(request);
  103 |     const futureDate = new Date(Date.now() + 3 * 86400_000).toISOString().slice(0, 10);
  104 | 
  105 |     const orderRes = await request.post(`${E2E_API_URL}/api/storefront/shops/${seed.shopId}/orders`, {
  106 |       headers: { Authorization: `Bearer ${customerAuth.session.token}` },
  107 |       data: {
  108 |         customerName: 'Rejected Refund Buyer',
  109 |         customerPhone: customerAuth.session.phone,
  110 |         customerEmail: 'e2e-rej-ref@e2e.cakestore.test',
  111 |         fulfillmentMethod: 'SELF_PICKUP',
  112 |         deliveryDate: futureDate,
  113 |         paymentMethod: 'COD',
  114 |         items: [{ productId: seed.truffleProductId, quantity: 1 }],
  115 |       },
  116 |     });
  117 |     expect(orderRes.ok()).toBe(true);
  118 |     const order = (await orderRes.json()) as { id: number; orderNumber: string };
  119 | 
  120 |     await request.patch(`${E2E_API_URL}/api/owner/orders/${order.id}/payment-status`, {
  121 |       headers: { Authorization: `Bearer ${ownerAuth.session.token}` },
  122 |       data: { paymentStatus: 'PAID', paymentNote: 'CASH_COLLECTED' },
  123 |     });
  124 | 
  125 |     // Customer submits refund request
  126 |     const reqRefundRes = await request.post(
  127 |       `${E2E_API_URL}/api/storefront/orders/${order.orderNumber}/refund-request`,
  128 |       {
  129 |         headers: { Authorization: `Bearer ${customerAuth.session.token}` },
  130 |         data: {
  131 |           requestedAmount: 300,
  132 |           refundMethod: 'MANUAL_UPI',
  133 |           reason: 'Late delivery',
  134 |           idempotencyKey: `e2e-cust-rej-${Date.now()}`,
  135 |         },
  136 |       }
  137 |     );
> 138 |     expect(reqRefundRes.ok()).toBe(true);
      |                               ^ Error: expect(received).toBe(expected) // Object.is equality
  139 | 
  140 |     // Owner rejects the refund
  141 |     const ownerListRes = await request.get(`${E2E_API_URL}/api/owner/refunds/orders/${order.id}`, {
  142 |       headers: { Authorization: `Bearer ${ownerAuth.session.token}` },
  143 |     });
  144 |     const refunds = (await ownerListRes.json()) as Array<{ id: number }>;
  145 |     const rejectRes = await request.post(
  146 |       `${E2E_API_URL}/api/owner/refunds/${refunds[0].id}/reject`,
  147 |       {
  148 |         headers: { Authorization: `Bearer ${ownerAuth.session.token}` },
  149 |         data: { rejectionReason: 'Cake already delivered on time' },
  150 |       }
  151 |     );
  152 |     expect(rejectRes.ok()).toBe(true);
  153 | 
  154 |     // Customer sees REJECTED + safe rejection reason
  155 |     await customerAuth.page.goto(`/orders/${order.orderNumber}`);
  156 |     await expect(customerAuth.page.getByText(/REJECTED/i).first()).toBeVisible();
  157 |     await expect(customerAuth.page.getByText('Cake already delivered on time').first()).toBeVisible();
  158 | 
  159 |     // Another customer cannot access this order's refund status
  160 |     const otherCustomer = await authenticateCustomerViaOtp(request);
  161 |     const crossCustRes = await request.get(
  162 |       `${E2E_API_URL}/api/storefront/orders/${order.orderNumber}/refund-status`,
  163 |       {
  164 |         headers: { Authorization: `Bearer ${otherCustomer.token}` },
  165 |       }
  166 |     );
  167 |     expect([401, 403, 404]).toContain(crossCustRes.status());
  168 |   });
  169 | });
  170 | 
```