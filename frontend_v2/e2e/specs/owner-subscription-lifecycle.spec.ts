import { test, expect } from '../fixtures/auth.fixture';
import { authenticateAdmin } from '../helpers/admin-auth';
import {
  ensureE2eCatalogSeeded,
  resetLifecycleSubscriptionFixtures,
  seedLifecycleSubscriptionFixtures,
} from '../helpers/catalog-seed';
import { applyStaffSessionToPage, authenticateOwnerWithCredentials } from '../helpers/owner-auth';
import {
  E2E_API_URL,
  SYNTHETIC_EXPIRED_OWNER,
  SYNTHETIC_OWNER,
  SYNTHETIC_SECOND_OWNER,
} from '../helpers/test-accounts';

const LIFECYCLE_OWNER_EMAIL = 'e2e-lifecycle-owner@e2e.cakestore.test';

function formatUtcDateForUi(isoUtcStr: string): string {
  const normalized = isoUtcStr.endsWith('Z') ? isoUtcStr : `${isoUtcStr}Z`;
  return new Date(normalized).toLocaleDateString('en-IN', {
    day: 'numeric',
    month: 'short',
    year: 'numeric',
  });
}

test.describe('M4.5 Owner Subscription Lifecycle E2E', () => {
  test.describe.configure({ mode: 'serial' });
  test('Scenario A: displays current active subscription details without expired lock', async ({
    ownerAuth,
    request,
  }) => {
    const seed = await ensureE2eCatalogSeeded(request);
    const { page, session } = ownerAuth;

    const currentRes = await request.get(`${E2E_API_URL}/api/owner/subscriptions/current`, {
      headers: { Authorization: `Bearer ${session.token}` },
    });
    expect(currentRes.status()).toBe(200);
    const currentSub = (await currentRes.json()) as {
      id: number;
      status: string;
      startDate: string;
      expiryDate: string;
      plan: { id: number; name: string; price: number };
    };
    expect(currentSub.status).toBe('ACTIVE');
    expect(currentSub.plan.name).toBe(seed.syntheticPlanName || 'E2E Synthetic Plan');

    await page.goto('/dashboard/owner/subscription');
    await expect(page).toHaveURL(/\/dashboard\/owner\/subscription/);

    // No expired-account lock modal
    await expect(page.getByText('Platform Subscription Expired')).toHaveCount(0);

    // Plan details, dates, price, and remaining days
    await expect(page.getByText('Active Plan').first()).toBeVisible();
    await expect(page.getByRole('heading', { name: currentSub.plan.name, level: 2 })).toBeVisible();
    await expect(page.getByText(/₹999/).first()).toBeVisible();
    await expect(page.getByText(/Started:/i).first()).toBeVisible();
    await expect(page.getByText(/Expires:/i).first()).toBeVisible();
    await expect(page.getByText(/days? remaining in billing cycle/i).first()).toBeVisible();
  });

  test('Scenarios B & C: cancels active subscription, verifies pending cancellation state, and resumes preserving expiry', async ({
    browser,
    request,
  }) => {
    test.setTimeout(90_000);
    await ensureE2eCatalogSeeded(request);
    const lifecycleSession = await authenticateOwnerWithCredentials(
      request,
      LIFECYCLE_OWNER_EMAIL,
      SYNTHETIC_OWNER.password
    );
    const authHeaders = { Authorization: `Bearer ${lifecycleSession.token}` };

    // Ensure clean active state before starting
    await request.post(`${E2E_API_URL}/api/owner/subscriptions/resume`, { headers: authHeaders });

    const beforeRes = await request.get(`${E2E_API_URL}/api/owner/subscriptions/current`, {
      headers: authHeaders,
    });
    expect(beforeRes.status()).toBe(200);
    const beforeSub = (await beforeRes.json()) as {
      id: number;
      status: string;
      expiryDate: string;
      cancelledAt: string | null;
    };
    expect(beforeSub.status).toBe('ACTIVE');
    expect(beforeSub.cancelledAt).toBeNull();

    const context = await browser.newContext();
    const page = await context.newPage();

    try {
      await applyStaffSessionToPage(page, lifecycleSession);
      await page.goto('/dashboard/owner/subscription');
      await expect(page.getByText('Active Plan').first()).toBeVisible();

      // Scenario B: Cancel subscription via UI
      await page.getByRole('button', { name: 'Cancel Subscription' }).click();
      await expect(page.getByText('Cancel Subscription Renewal')).toBeVisible();
      await page.locator('#cancel-reason').fill('E2E lifecycle cancellation check');

      const cancelWait = page.waitForResponse(
        (res) => res.url().includes('/api/owner/subscriptions/cancel') && res.request().method() === 'POST'
      );
      await page.getByRole('button', { name: 'Confirm Cancellation' }).click();
      const cancelResponse = await cancelWait;
      expect(cancelResponse.status()).toBe(200);

      await expect(page.getByText(/scheduled for cancellation/i).first()).toBeVisible();
      await expect(page.getByText('Subscription Scheduled for Cancellation')).toBeVisible();
      await expect(page.getByText('Pending Cancellation').first()).toBeVisible();
      await expect(page.getByText('PENDING CANCELLATION').first()).toBeVisible();

      // Verify cancellation metadata in API
      const afterCancelRes = await request.get(`${E2E_API_URL}/api/owner/subscriptions/current`, {
        headers: authHeaders,
      });
      expect(afterCancelRes.status()).toBe(200);
      const afterCancelSub = (await afterCancelRes.json()) as {
        status: string;
        expiryDate: string;
        cancelledAt: string | null;
        cancellationReason: string | null;
      };
      expect(afterCancelSub.status).toBe('ACTIVE');
      expect(afterCancelSub.cancelledAt).not.toBeNull();
      expect(afterCancelSub.cancellationReason).toBe('E2E lifecycle cancellation check');
      expect(afterCancelSub.expiryDate).toBe(beforeSub.expiryDate);

      // Operational route remains accessible until expiry
      await page.goto('/dashboard/owner/products');
      await expect(page.getByText(/Subscription Expired|Your subscription is inactive or has expired/i)).toHaveCount(0);

      // Scenario C: Resume subscription via UI
      await page.goto('/dashboard/owner/subscription');
      const resumeWait = page.waitForResponse(
        (res) => res.url().includes('/api/owner/subscriptions/resume') && res.request().method() === 'POST'
      );
      await page.getByRole('button', { name: 'Resume Subscription' }).first().click();
      const resumeResponse = await resumeWait;
      expect(resumeResponse.status()).toBe(200);

      await expect(page.getByText(/scheduled cancellation has been reversed/i).first()).toBeVisible();
      await expect(page.getByText('Active Plan').first()).toBeVisible();
      await expect(page.getByText('Subscription Scheduled for Cancellation')).toHaveCount(0);

      // Verify API cleared cancellation metadata & preserved original expiryDate
      const afterResumeRes = await request.get(`${E2E_API_URL}/api/owner/subscriptions/current`, {
        headers: authHeaders,
      });
      expect(afterResumeRes.status()).toBe(200);
      const afterResumeSub = (await afterResumeRes.json()) as {
        status: string;
        expiryDate: string;
        cancelledAt: string | null;
        cancellationReason: string | null;
      };
      expect(afterResumeSub.status).toBe('ACTIVE');
      expect(afterResumeSub.cancelledAt).toBeNull();
      expect(afterResumeSub.cancellationReason).toBeNull();
      expect(afterResumeSub.expiryDate).toBe(beforeSub.expiryDate);

      // Repeated resume is safe & idempotent
      const repeatResumeRes = await request.post(`${E2E_API_URL}/api/owner/subscriptions/resume`, {
        headers: authHeaders,
      });
      expect(repeatResumeRes.status()).toBe(200);
      const repeatResumeSub = (await repeatResumeRes.json()) as {
        expiryDate: string;
        cancelledAt: string | null;
      };
      expect(repeatResumeSub.cancelledAt).toBeNull();
      expect(repeatResumeSub.expiryDate).toBe(beforeSub.expiryDate);
    } finally {
      await request.post(`${E2E_API_URL}/api/owner/subscriptions/resume`, { headers: authHeaders }).catch(() => {});
      await context.close();
    }
  });

  test('Scenario F: enforces expired subscription lock on operational routes while keeping billing accessible', async ({
    browser,
    request,
  }) => {
    await ensureE2eCatalogSeeded(request);
    const expiredSession = await authenticateOwnerWithCredentials(
      request,
      SYNTHETIC_EXPIRED_OWNER.email,
      SYNTHETIC_EXPIRED_OWNER.password
    );
    const authHeaders = { Authorization: `Bearer ${expiredSession.token}` };

    // Backend rejects prohibited operational endpoints
    const productsApiRes = await request.get(`${E2E_API_URL}/api/owner/products`, {
      headers: authHeaders,
    });
    expect(productsApiRes.status()).toBe(403);

    const context = await browser.newContext();
    const page = await context.newPage();
    try {
      await applyStaffSessionToPage(page, expiredSession);

      await page.goto('/dashboard/owner/products');
      await expect(
        page.getByText(/Subscription Expired|Your subscription is inactive or has expired/i).first()
      ).toBeVisible();
      await expect(page.getByRole('link', { name: /Renew Subscription|Proceed to Billing/i }).first()).toBeVisible();

      // Subscription/billing route remains accessible
      await page.goto('/dashboard/owner/subscription');
      await expect(page).toHaveURL(/\/dashboard\/owner\/subscription/);
      await expect(page.getByText('Platform Subscription Expired')).toBeVisible();
      await expect(page.getByRole('button', { name: 'Renew Now' })).toBeVisible();
    } finally {
      await context.close();
    }
  });

  test('Scenario G: suspended shop blocks renewal but permits cancellation without lifting suspension', async ({
    browser,
    request,
  }) => {
    test.setTimeout(90_000);
    const seed = await ensureE2eCatalogSeeded(request);
    expect(seed.lifecycleShopId).toBeTruthy();

    const adminSession = await authenticateAdmin(request);
    const lifecycleSession = await authenticateOwnerWithCredentials(
      request,
      LIFECYCLE_OWNER_EMAIL,
      SYNTHETIC_OWNER.password
    );

    const adminHeaders = { Authorization: `Bearer ${adminSession.token}` };
    const ownerHeaders = { Authorization: `Bearer ${lifecycleSession.token}` };
    const context = await browser.newContext();
    const page = await context.newPage();

    try {
      // Suspend synthetic lifecycle shop via Admin API
      const suspendRes = await request.patch(
        `${E2E_API_URL}/api/admin/shops/${seed.lifecycleShopId}/status`,
        {
          headers: adminHeaders,
          data: { status: 'SUSPENDED', reason: 'E2E suspended subscription restriction test' },
        }
      );
      expect(suspendRes.status()).toBe(200);

      await applyStaffSessionToPage(page, lifecycleSession);
      await page.goto('/dashboard/owner/subscription');

      await expect(page.getByText('Bakery Account Suspended by Administration')).toBeVisible();
      const blockedRenewalBtn = page.getByRole('button', { name: 'Renewal Blocked (Suspended)' });
      await expect(blockedRenewalBtn).toBeVisible();
      await expect(blockedRenewalBtn).toBeDisabled();
      await expect(page.getByRole('button', { name: 'Cancel Subscription' })).toBeEnabled();

      // Backend rejects subscription payment initiation for suspended shop (403)
      const initPaymentRes = await request.post(
        `${E2E_API_URL}/api/owner/payments/initiate-subscription`,
        {
          headers: ownerHeaders,
          data: { planId: seed.syntheticPlanId || 3 },
        }
      );
      expect(initPaymentRes.status()).toBe(403);

      // Cancellation remains permitted while suspended
      const cancelRes = await request.post(`${E2E_API_URL}/api/owner/subscriptions/cancel`, {
        headers: ownerHeaders,
        data: { reason: 'E2E cancel while suspended' },
      });
      expect(cancelRes.status()).toBe(200);
      const cancelledSub = (await cancelRes.json()) as { cancelledAt: string | null };
      expect(cancelledSub.cancelledAt).not.toBeNull();

      // Verify cancellation did not lift administrative suspension
      const shopCheckRes = await request.get(`${E2E_API_URL}/api/shops/my-shop`, {
        headers: ownerHeaders,
      });
      expect(shopCheckRes.status()).toBe(200);
      const shopData = (await shopCheckRes.json()) as { status: string };
      expect(shopData.status).toBe('SUSPENDED');
    } finally {
      await request.post(`${E2E_API_URL}/api/owner/subscriptions/resume`, { headers: ownerHeaders }).catch(() => {});
      await request
        .patch(`${E2E_API_URL}/api/admin/shops/${seed.lifecycleShopId}/status`, {
          headers: adminHeaders,
          data: { status: 'ACTIVE' },
        })
        .catch(() => {});
      await context.close();
    }
  });

  test('Scenarios H (API/UI surface) & I: enforces cross-tenant subscription, payment, and invoice isolation', async ({
    ownerAuth,
    request,
  }) => {
    await ensureE2eCatalogSeeded(request);
    const ownerA = ownerAuth;
    const ownerBSession = await authenticateOwnerWithCredentials(
      request,
      SYNTHETIC_SECOND_OWNER.email,
      SYNTHETIC_SECOND_OWNER.password
    );

    const headersA = { Authorization: `Bearer ${ownerA.session.token}` };
    const headersB = { Authorization: `Bearer ${ownerBSession.token}` };

    // UI loads Billing & Payment History section cleanly for Owner A
    await ownerA.page.goto('/dashboard/owner/subscription');
    await expect(ownerA.page.getByRole('heading', { name: 'Billing & Payment History' })).toBeVisible();

    // Owner A and Owner B retrieve only their own subscriptions
    const subARes = await request.get(`${E2E_API_URL}/api/owner/subscriptions/current`, { headers: headersA });
    const subBRes = await request.get(`${E2E_API_URL}/api/owner/subscriptions/current`, { headers: headersB });
    expect(subARes.status()).toBe(200);
    expect(subBRes.status()).toBe(200);
    const subA = (await subARes.json()) as { id: number };
    const subB = (await subBRes.json()) as { id: number };
    expect(subA.id).not.toBe(subB.id);

    // Queued & payment endpoints succeed with tenant-scoped responses
    const queuedARes = await request.get(`${E2E_API_URL}/api/owner/subscriptions/queued`, { headers: headersA });
    const queuedBRes = await request.get(`${E2E_API_URL}/api/owner/subscriptions/queued`, { headers: headersB });
    expect(queuedARes.status()).toBe(200);
    expect(queuedBRes.status()).toBe(200);

    const payARes = await request.get(`${E2E_API_URL}/api/owner/payments`, { headers: headersA });
    const payBRes = await request.get(`${E2E_API_URL}/api/owner/payments`, { headers: headersB });
    expect(payARes.status()).toBe(200);
    expect(payBRes.status()).toBe(200);

    // Non-owned/non-existent invoice download is rejected
    const invoiceRejectRes = await request.get(`${E2E_API_URL}/api/owner/payments/999999/invoice`, {
      headers: headersA,
    });
    expect([400, 403, 404]).toContain(invoiceRejectRes.status());

    // Unauthenticated access to all subscription & payment endpoints is rejected (401)
    const unauthEndpoints: Array<{ method: 'GET' | 'POST'; path: string }> = [
      { method: 'GET', path: '/api/owner/subscriptions/current' },
      { method: 'GET', path: '/api/owner/subscriptions/queued' },
      { method: 'POST', path: '/api/owner/subscriptions/cancel' },
      { method: 'POST', path: '/api/owner/subscriptions/resume' },
      { method: 'GET', path: '/api/owner/payments' },
      { method: 'GET', path: '/api/owner/payments/1/invoice' },
    ];
    for (const ep of unauthEndpoints) {
      const res =
        ep.method === 'GET'
          ? await request.get(`${E2E_API_URL}${ep.path}`)
          : await request.post(`${E2E_API_URL}${ep.path}`, { data: {} });
      expect(res.status()).toBe(401);
    }
  });

  test('Scenario D: displays queued subscription plan with scheduled badges and preserves active plan', async ({
    browser,
    request,
  }) => {
    await ensureE2eCatalogSeeded(request);
    await resetLifecycleSubscriptionFixtures(request);

    const context = await browser.newContext();
    const page = await context.newPage();

    try {
      const seeded = await seedLifecycleSubscriptionFixtures(request);
      const lifecycleSession = await authenticateOwnerWithCredentials(
        request,
        LIFECYCLE_OWNER_EMAIL,
        SYNTHETIC_OWNER.password
      );
      await applyStaffSessionToPage(page, lifecycleSession);
      await page.goto('/dashboard/owner/subscription');

      // Primary active plan remains unchanged
      await expect(page.getByText('Active Plan').first()).toBeVisible();
      await expect(page.getByRole('heading', { name: 'E2E Synthetic Plan', level: 2 })).toBeVisible();

      // Upcoming Scheduled Plan(s) section
      const upcomingSection = page.locator('div.rounded-3xl', {
        has: page.getByRole('heading', { name: /Upcoming Scheduled Plan/i }),
      });
      await expect(upcomingSection).toBeVisible();
      await expect(upcomingSection.getByText('Queued', { exact: true })).toBeVisible();
      await expect(upcomingSection.getByText('Scheduled', { exact: true }).first()).toBeVisible();

      await expect(upcomingSection.getByText(seeded.tier1PlanName, { exact: true })).toBeVisible();
      await expect(upcomingSection.getByText(formatUtcDateForUi(seeded.queued1StartDate)).first()).toBeVisible();
      await expect(upcomingSection.getByText(formatUtcDateForUi(seeded.queued1ExpiryDate)).first()).toBeVisible();
    } finally {
      await resetLifecycleSubscriptionFixtures(request).catch(() => {});
      await context.close();
    }
  });

  test('Scenario E: displays multiple queued plans in chronological order without duplicates on repeated seed', async ({
    browser,
    request,
  }) => {
    await ensureE2eCatalogSeeded(request);
    await resetLifecycleSubscriptionFixtures(request);

    const context = await browser.newContext();
    const page = await context.newPage();

    try {
      const seededFirst = await seedLifecycleSubscriptionFixtures(request);
      const seededSecond = await seedLifecycleSubscriptionFixtures(request);
      expect(seededSecond.queued1Id).toBe(seededFirst.queued1Id);
      expect(seededSecond.queued2Id).toBe(seededFirst.queued2Id);

      const lifecycleSession = await authenticateOwnerWithCredentials(
        request,
        LIFECYCLE_OWNER_EMAIL,
        SYNTHETIC_OWNER.password
      );
      const queuedRes = await request.get(`${E2E_API_URL}/api/owner/subscriptions/queued`, {
        headers: { Authorization: `Bearer ${lifecycleSession.token}` },
      });
      expect(queuedRes.status()).toBe(200);
      const queuedList = (await queuedRes.json()) as Array<{
        id: number;
        planName: string;
        startDate: string;
        expiryDate: string;
      }>;
      const tier1Index = queuedList.findIndex((q) => q.planName === seededFirst.tier1PlanName);
      const tier2Index = queuedList.findIndex((q) => q.planName === seededFirst.tier2PlanName);
      expect(tier1Index).toBeGreaterThanOrEqual(0);
      expect(tier2Index).toBeGreaterThan(tier1Index);
      expect(queuedList[tier2Index].startDate).toBe(queuedList[tier1Index].expiryDate);

      await applyStaffSessionToPage(page, lifecycleSession);
      await page.goto('/dashboard/owner/subscription');

      const upcomingSection = page.locator('div.rounded-3xl', {
        has: page.getByRole('heading', { name: /Upcoming Scheduled Plan/i }),
      });
      await expect(upcomingSection).toBeVisible();

      await expect(upcomingSection.getByText(seededFirst.tier1PlanName, { exact: true })).toHaveCount(1);
      await expect(upcomingSection.getByText(seededFirst.tier2PlanName, { exact: true })).toHaveCount(1);

      const tier1Y = (await upcomingSection.getByText(seededFirst.tier1PlanName, { exact: true }).boundingBox())?.y ?? 0;
      const tier2Y = (await upcomingSection.getByText(seededFirst.tier2PlanName, { exact: true }).boundingBox())?.y ?? 0;
      expect(tier1Y).toBeLessThan(tier2Y);

      await expect(upcomingSection.getByText(formatUtcDateForUi(seededFirst.queued2StartDate)).first()).toBeVisible();
      await expect(upcomingSection.getByText(formatUtcDateForUi(seededFirst.queued2ExpiryDate)).first()).toBeVisible();
    } finally {
      await resetLifecycleSubscriptionFixtures(request).catch(() => {});
      await context.close();
    }
  });

  test('Scenario H: displays completed and failed payment history, downloads valid PDF invoice, and enforces tenant isolation', async ({
    browser,
    request,
  }) => {
    await ensureE2eCatalogSeeded(request);
    await resetLifecycleSubscriptionFixtures(request);

    const context = await browser.newContext();
    const page = await context.newPage();

    try {
      const seeded = await seedLifecycleSubscriptionFixtures(request);
      const lifecycleSession = await authenticateOwnerWithCredentials(
        request,
        LIFECYCLE_OWNER_EMAIL,
        SYNTHETIC_OWNER.password
      );
      await applyStaffSessionToPage(page, lifecycleSession);
      await page.goto('/dashboard/owner/subscription');

      const completedRow = page.locator('tbody tr', { hasText: 'e2e_sub_order_completed_1' });
      const failedRow = page.locator('tbody tr', { hasText: 'e2e_sub_order_failed_1' });

      await expect(completedRow).toBeVisible();
      await expect(failedRow).toBeVisible();
      await expect(completedRow.getByText('Completed', { exact: true })).toBeVisible();
      await expect(failedRow.getByText('Failed', { exact: true })).toBeVisible();
      await expect(failedRow.getByText('E2E synthetic card declined')).toBeVisible();

      // Failed payment has no invoice download button; completed payment has PDF Invoice button
      await expect(failedRow.getByRole('button', { name: 'PDF Invoice' })).toHaveCount(0);
      const invoiceButton = completedRow.getByRole('button', { name: 'PDF Invoice' });
      await expect(invoiceButton).toBeVisible();

      // Trigger invoice download through UI and verify valid PDF response
      const invoiceResponsePromise = page.waitForResponse(
        (res) =>
          res.url().includes(`/api/owner/payments/${seeded.completedPaymentId}/invoice`) &&
          res.request().method() === 'GET'
      );
      await invoiceButton.click();
      const invoiceResponse = await invoiceResponsePromise;
      expect(invoiceResponse.status()).toBe(200);
      const contentType = invoiceResponse.headers()['content-type'] || '';
      expect(contentType.toLowerCase()).toContain('application/pdf');
      const pdfBytes = await invoiceResponse.body();
      expect(pdfBytes.length).toBeGreaterThan(0);
      expect(pdfBytes.subarray(0, 5).toString('ascii')).toBe('%PDF-');

      // Cross-tenant isolation: another synthetic owner cannot download this invoice
      const otherOwnerSession = await authenticateOwnerWithCredentials(
        request,
        SYNTHETIC_SECOND_OWNER.email,
        SYNTHETIC_SECOND_OWNER.password
      );
      const crossTenantRes = await request.get(
        `${E2E_API_URL}/api/owner/payments/${seeded.completedPaymentId}/invoice`,
        { headers: { Authorization: `Bearer ${otherOwnerSession.token}` } }
      );
      expect([400, 403, 404]).toContain(crossTenantRes.status());
      const crossBody = await crossTenantRes.body();
      expect(crossBody.subarray(0, 5).toString('ascii')).not.toBe('%PDF-');

      // Unauthenticated access is rejected with 401
      const unauthInvoiceRes = await request.get(
        `${E2E_API_URL}/api/owner/payments/${seeded.completedPaymentId}/invoice`
      );
      expect(unauthInvoiceRes.status()).toBe(401);
    } finally {
      await resetLifecycleSubscriptionFixtures(request).catch(() => {});
      await context.close();
    }
  });
});
