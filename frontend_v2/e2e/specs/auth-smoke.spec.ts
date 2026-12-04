import { test, expect } from '../fixtures/auth.fixture';
import {
  E2E_API_URL,
  E2E_OTP_CAPTURE_TOKEN,
  nextSyntheticCustomerPhone,
} from '../helpers/test-accounts';
import { fetchCapturedOtp } from '../helpers/otp-capture';
import { clearCustomerSessionFromPage } from '../helpers/customer-auth';

test.describe('R-03.4.2 E2E Authentication & Role Isolation Smoke Suite', () => {
  test('E2E OTP capture endpoint rejects missing and invalid capture tokens', async ({ request }) => {
    const phone = nextSyntheticCustomerPhone();

    const missingRes = await request.get(`${E2E_API_URL}/__e2e__/otp`, {
      params: { phone },
    });
    expect(missingRes.status()).toBe(401);

    const invalidRes = await request.get(`${E2E_API_URL}/__e2e__/otp`, {
      params: { phone },
      headers: { 'X-E2E-Otp-Token': 'invalid-capture-token' },
    });
    expect(invalidRes.status()).toBe(401);

    const missingOtpRes = await request.get(`${E2E_API_URL}/__e2e__/otp`, {
      params: { phone },
      headers: { 'X-E2E-Otp-Token': E2E_OTP_CAPTURE_TOKEN },
    });
    expect(missingOtpRes.status()).toBe(404);
  });

  test('Customer OTP flow: request, capture, reject invalid OTP, verify valid OTP, and logout cleanly', async ({
    request,
    customerAuth,
  }) => {
    // 1. Fresh phone verifies invalid OTP rejection
    const freshPhone = nextSyntheticCustomerPhone();
    const reqRes = await request.post(`${E2E_API_URL}/api/customer/storefront/tracking/request-otp`, {
      data: { phone: freshPhone },
    });
    expect(reqRes.ok()).toBe(true);

    const capturedOtp = await fetchCapturedOtp(request, freshPhone);
    expect(capturedOtp).toMatch(/^\d{6}$/);

    const wrongOtp = capturedOtp === '000000' ? '111111' : '000000';
    const badVerify = await request.post(`${E2E_API_URL}/api/customer/storefront/tracking/verify-otp`, {
      data: { phone: freshPhone, otp: wrongOtp },
    });
    expect(badVerify.ok()).toBe(false);

    // 2. Customer fixture authenticated via real OTP verification can access customer tracking orders
    const ordersRes = await request.get(`${E2E_API_URL}/api/customer/storefront/tracking/orders`, {
      headers: { Authorization: `Bearer ${customerAuth.session.token}` },
    });
    expect(ordersRes.status()).toBe(200);

    // 3. Session storage holds only guest keys and clears on logout
    const storedBefore = await customerAuth.page.evaluate(() => ({
      guestToken: sessionStorage.getItem('cakeStoreGuestToken'),
      staffToken: localStorage.getItem('cakestore_token'),
    }));
    expect(storedBefore.guestToken).toBeTruthy();
    expect(storedBefore.staffToken).toBeNull();

    await clearCustomerSessionFromPage(customerAuth.page);
    const storedAfter = await customerAuth.page.evaluate(() =>
      sessionStorage.getItem('cakeStoreGuestToken')
    );
    expect(storedAfter).toBeNull();
  });

  test('Shop Owner authenticates via /api/auth/login, accesses /api/owner/orders, and unauthenticated is rejected', async ({
    request,
    ownerAuth,
  }) => {
    expect(ownerAuth.session.user.role).toMatch(/SHOP_OWNER/);

    const unauthRes = await request.get(`${E2E_API_URL}/api/owner/orders`);
    expect(unauthRes.status()).toBe(401);

    const ownerOrdersRes = await request.get(`${E2E_API_URL}/api/owner/orders`, {
      headers: { Authorization: `Bearer ${ownerAuth.session.token}` },
    });
    expect(ownerOrdersRes.status()).toBe(200);

    await ownerAuth.page.goto('/dashboard/owner/orders');
    await expect(ownerAuth.page).toHaveURL(/\/dashboard\/owner\/orders/);
  });

  test('Admin authenticates via /api/auth/login, accesses /api/admin/dashboard/stats, and unauthenticated is rejected', async ({
    request,
    adminAuth,
  }) => {
    expect(adminAuth.session.user.role).toMatch(/ADMIN/);

    const unauthRes = await request.get(`${E2E_API_URL}/api/admin/dashboard/stats`);
    expect(unauthRes.status()).toBe(401);

    const statsRes = await request.get(`${E2E_API_URL}/api/admin/dashboard/stats`, {
      headers: { Authorization: `Bearer ${adminAuth.session.token}` },
    });
    expect(statsRes.status()).toBe(200);

    await adminAuth.page.goto('/admin');
    await expect(adminAuth.page).toHaveURL(/\/admin/);
  });

  test('Role isolation: CUSTOMER and SHOP_OWNER are blocked from higher-privilege endpoints and sessions do not leak', async ({
    request,
    customerAuth,
    ownerAuth,
    adminAuth,
  }) => {
    test.setTimeout(60_000);
    // CUSTOMER -> Owner & Admin endpoints rejected (403)
    const custToOwner = await request.get(`${E2E_API_URL}/api/owner/orders`, {
      headers: { Authorization: `Bearer ${customerAuth.session.token}` },
    });
    expect(custToOwner.status()).toBe(403);

    const custToAdmin = await request.get(`${E2E_API_URL}/api/admin/dashboard/stats`, {
      headers: { Authorization: `Bearer ${customerAuth.session.token}` },
    });
    expect(custToAdmin.status()).toBe(403);

    // SHOP_OWNER -> Admin endpoint rejected (403)
    const ownerToAdmin = await request.get(`${E2E_API_URL}/api/admin/dashboard/stats`, {
      headers: { Authorization: `Bearer ${ownerAuth.session.token}` },
    });
    expect(ownerToAdmin.status()).toBe(403);

    // Admin browser context does not inherit customer guest token
    const adminGuestToken = await adminAuth.page.evaluate(() =>
      sessionStorage.getItem('cakeStoreGuestToken')
    );
    expect(adminGuestToken).toBeNull();
  });
});
