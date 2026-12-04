import { APIRequestContext, Page } from '@playwright/test';
import { E2E_API_URL, nextSyntheticCustomerPhone } from './test-accounts';
import { fetchCapturedOtp } from './otp-capture';

export interface CustomerSession {
  phone: string;
  token: string;
}

export async function authenticateCustomerViaOtp(
  request: APIRequestContext,
  phone: string = nextSyntheticCustomerPhone()
): Promise<CustomerSession> {
  const reqRes = await request.post(`${E2E_API_URL}/api/customer/storefront/tracking/request-otp`, {
    data: { phone },
  });
  if (!reqRes.ok()) {
    throw new Error(`Customer OTP request failed with HTTP ${reqRes.status()}`);
  }

  const otp = await fetchCapturedOtp(request, phone);

  const verifyRes = await request.post(`${E2E_API_URL}/api/customer/storefront/tracking/verify-otp`, {
    data: { phone, otp },
  });
  if (!verifyRes.ok()) {
    throw new Error(`Customer OTP verification failed with HTTP ${verifyRes.status()}`);
  }

  const body = (await verifyRes.json()) as { token: string };
  if (!body.token) {
    throw new Error('Customer OTP verification response did not include a token');
  }

  return { phone, token: body.token };
}

export async function applyCustomerSessionToPage(page: Page, session: CustomerSession): Promise<void> {
  await page.goto('/');
  await page.evaluate(
    ({ token, phone }) => {
      sessionStorage.setItem('cakeStoreGuestToken', token);
      sessionStorage.setItem('cakeStoreGuestPhone', phone);
    },
    session
  );
}

export async function clearCustomerSessionFromPage(page: Page): Promise<void> {
  await page.evaluate(() => {
    sessionStorage.removeItem('cakeStoreGuestToken');
    sessionStorage.removeItem('cakeStoreGuestPhone');
    sessionStorage.removeItem('cakeStoreGuestEmail');
    sessionStorage.removeItem('cakeStoreGuestUser');
  });
}
