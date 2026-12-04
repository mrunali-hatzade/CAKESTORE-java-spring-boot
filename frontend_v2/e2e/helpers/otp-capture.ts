import { APIRequestContext } from '@playwright/test';
import { E2E_API_URL, E2E_OTP_CAPTURE_TOKEN } from './test-accounts';

export async function fetchCapturedOtp(
  request: APIRequestContext,
  phone: string,
  timeoutMs = 5000
): Promise<string> {
  const deadline = Date.now() + timeoutMs;
  let lastStatus = 0;

  while (Date.now() < deadline) {
    const res = await request.get(`${E2E_API_URL}/__e2e__/otp`, {
      params: { phone },
      headers: {
        'X-E2E-Otp-Token': E2E_OTP_CAPTURE_TOKEN,
      },
    });
    lastStatus = res.status();
    if (res.ok()) {
      const body = (await res.json()) as { otp?: string };
      if (body.otp) {
        return body.otp;
      }
    }
    await new Promise((r) => setTimeout(r, 150));
  }

  throw new Error(
    `Failed to retrieve captured OTP for synthetic phone ending in ${phone.slice(-4)} (last HTTP status: ${lastStatus})`
  );
}
