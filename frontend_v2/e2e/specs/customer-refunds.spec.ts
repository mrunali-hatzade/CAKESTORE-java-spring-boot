import { test, expect } from '../fixtures/auth.fixture';
import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';
import { authenticateCustomerViaOtp } from '../helpers/customer-auth';
import { E2E_API_URL } from '../helpers/test-accounts';

test.describe('R-03.4.6 Customer Refund Request, Tracking & Access Isolation', () => {
  test('blocks refund on unpaid COD order, validates inputs, submits partial refund on paid order, and persists across reload', async ({
    customerAuth,
    ownerAuth,
    request,
  }) => {
    test.setTimeout(90_000);
    const seed = await ensureE2eCatalogSeeded(request);
    const futureDate = new Date(Date.now() + 3 * 86400_000).toISOString().slice(0, 10);

    // 1. Unpaid COD order -> not eligible for refund
    const unpaidRes = await request.post(`${E2E_API_URL}/api/storefront/shops/${seed.shopId}/orders`, {
      headers: { Authorization: `Bearer ${customerAuth.session.token}` },
      data: {
        customerName: 'Unpaid Refund Buyer',
        customerPhone: customerAuth.session.phone,
        customerEmail: 'e2e-unpaid-ref@e2e.cakestore.test',
        fulfillmentMethod: 'SELF_PICKUP',
        deliveryDate: futureDate,
        paymentMethod: 'COD',
        items: [{ productId: seed.truffleProductId, quantity: 1 }],
      },
    });
    expect(unpaidRes.ok()).toBe(true);
    const unpaidOrder = (await unpaidRes.json()) as { id: number; orderNumber: string };

    await customerAuth.page.goto(`/orders/${unpaidOrder.orderNumber}`);
    await expect(customerAuth.page.getByText(unpaidOrder.orderNumber).first()).toBeVisible();
    await expect(customerAuth.page.getByRole('button', { name: /Request Refund/i })).toHaveCount(0);

    // 2. Paid COD order (owner records CASH_COLLECTED) -> eligible for refund
    const paidRes = await request.post(`${E2E_API_URL}/api/storefront/shops/${seed.shopId}/orders`, {
      headers: { Authorization: `Bearer ${customerAuth.session.token}` },
      data: {
        customerName: 'Paid Refund Buyer',
        customerPhone: customerAuth.session.phone,
        customerEmail: 'e2e-paid-ref@e2e.cakestore.test',
        fulfillmentMethod: 'SELF_PICKUP',
        deliveryDate: futureDate,
        paymentMethod: 'COD',
        items: [{ productId: seed.truffleProductId, quantity: 1 }],
      },
    });
    expect(paidRes.ok()).toBe(true);
    const paidOrder = (await paidRes.json()) as { id: number; orderNumber: string };

    const markPaidRes = await request.patch(
      `${E2E_API_URL}/api/owner/orders/${paidOrder.id}/payment-status`,
      {
        headers: { Authorization: `Bearer ${ownerAuth.session.token}` },
        data: { paymentStatus: 'PAID', paymentNote: 'CASH_COLLECTED' },
      }
    );
    expect(markPaidRes.ok()).toBe(true);

    const { page } = customerAuth;
    await page.goto(`/orders/${paidOrder.orderNumber}`);
    await expect(page.getByText('Eligible for Refund Request')).toBeVisible();
    await expect(page.getByText('₹550.00').first()).toBeVisible();

    await page.getByRole('button', { name: /Request Refund/i }).click();

    // Validation: amount > capacity blocked
    const amountInput = page.getByLabel(/Refund Amount/i);
    await amountInput.fill('700');
    await page.getByLabel(/Reason for Refund/i).fill('Damaged cake');
    await page.getByRole('button', { name: /Review & Submit/i }).click();
    await expect(page.getByText('Confirm Refund Request')).toHaveCount(0);

    // Validation: short reason blocked
    await amountInput.fill('250');
    await page.getByLabel(/Reason for Refund/i).fill('ab');
    await page.getByRole('button', { name: /Review & Submit/i }).click();
    await expect(page.getByText('Confirm Refund Request')).toHaveCount(0);

    // Valid partial refund request submission
    await page.getByLabel(/Reason for Refund/i).fill('Icing melted in transit');
    await page.getByRole('button', { name: /Review & Submit/i }).click();
    await expect(page.getByText('Confirm Refund Request')).toBeVisible();
    await page.getByRole('button', { name: 'Submit Request' }).click();

    await expect(page.getByText(/REQUESTED/i).first()).toBeVisible();
    await expect(page.getByText('Icing melted in transit').first()).toBeVisible();

    // Reload preserves persisted refund request
    await page.reload();
    await expect(page.getByText(/REQUESTED/i).first()).toBeVisible();
    await expect(page.getByText('Icing melted in transit').first()).toBeVisible();
  });

  test('reflects REJECTED status with reason and blocks cross-customer refund access', async ({
    customerAuth,
    ownerAuth,
    request,
  }) => {
    test.setTimeout(90_000);
    const seed = await ensureE2eCatalogSeeded(request);
    const futureDate = new Date(Date.now() + 3 * 86400_000).toISOString().slice(0, 10);

    const orderRes = await request.post(`${E2E_API_URL}/api/storefront/shops/${seed.shopId}/orders`, {
      headers: { Authorization: `Bearer ${customerAuth.session.token}` },
      data: {
        customerName: 'Rejected Refund Buyer',
        customerPhone: customerAuth.session.phone,
        customerEmail: 'e2e-rej-ref@e2e.cakestore.test',
        fulfillmentMethod: 'SELF_PICKUP',
        deliveryDate: futureDate,
        paymentMethod: 'COD',
        items: [{ productId: seed.truffleProductId, quantity: 1 }],
      },
    });
    expect(orderRes.ok()).toBe(true);
    const order = (await orderRes.json()) as { id: number; orderNumber: string };

    await request.patch(`${E2E_API_URL}/api/owner/orders/${order.id}/payment-status`, {
      headers: { Authorization: `Bearer ${ownerAuth.session.token}` },
      data: { paymentStatus: 'PAID', paymentNote: 'CASH_COLLECTED' },
    });

    // Customer submits refund request
    const reqRefundRes = await request.post(
      `${E2E_API_URL}/api/storefront/orders/${order.orderNumber}/refund-request`,
      {
        headers: { Authorization: `Bearer ${customerAuth.session.token}` },
        data: {
          requestedAmount: 300,
          refundMethod: 'MANUAL_UPI',
          reason: 'Late delivery',
          idempotencyKey: `e2e-cust-rej-${Date.now()}`,
        },
      }
    );
    expect(reqRefundRes.ok()).toBe(true);

    // Owner rejects the refund
    const ownerListRes = await request.get(`${E2E_API_URL}/api/owner/refunds/orders/${order.id}`, {
      headers: { Authorization: `Bearer ${ownerAuth.session.token}` },
    });
    const refunds = (await ownerListRes.json()) as Array<{ id: number }>;
    const rejectRes = await request.post(
      `${E2E_API_URL}/api/owner/refunds/${refunds[0].id}/reject`,
      {
        headers: { Authorization: `Bearer ${ownerAuth.session.token}` },
        data: { rejectionReason: 'Cake already delivered on time' },
      }
    );
    expect(rejectRes.ok()).toBe(true);

    // Customer sees REJECTED + safe rejection reason
    await customerAuth.page.goto(`/orders/${order.orderNumber}`);
    await expect(customerAuth.page.getByText(/REJECTED/i).first()).toBeVisible();
    await expect(customerAuth.page.getByText('Cake already delivered on time').first()).toBeVisible();

    // Another customer cannot access this order's refund status
    const otherCustomer = await authenticateCustomerViaOtp(request);
    const crossCustRes = await request.get(
      `${E2E_API_URL}/api/storefront/orders/${order.orderNumber}/refund-status`,
      {
        headers: { Authorization: `Bearer ${otherCustomer.token}` },
      }
    );
    expect([401, 403, 404]).toContain(crossCustRes.status());
  });
});
