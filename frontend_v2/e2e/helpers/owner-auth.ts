import { APIRequestContext, Page } from '@playwright/test';
import { E2E_API_URL, SYNTHETIC_OWNER } from './test-accounts';

export interface StaffSession {
  token: string;
  user: {
    id: number;
    email: string;
    role: string;
    shopId?: number | null;
    fullName?: string | null;
  };
}

export async function authenticateOwnerWithCredentials(
  request: APIRequestContext,
  email: string,
  password: string
): Promise<StaffSession> {
  const res = await request.post(`${E2E_API_URL}/api/auth/login`, {
    data: { email, password },
  });
  if (!res.ok()) {
    throw new Error(`Owner login failed with HTTP ${res.status()}`);
  }

  const data = await res.json();
  return {
    token: data.token,
    user: {
      id: data.id,
      email: data.email,
      role: data.role,
      shopId: data.shopId,
      fullName: data.fullName,
    },
  };
}

export async function authenticateOwner(request: APIRequestContext): Promise<StaffSession> {
  return authenticateOwnerWithCredentials(request, SYNTHETIC_OWNER.email, SYNTHETIC_OWNER.password);
}

export async function applyStaffSessionToPage(page: Page, session: StaffSession): Promise<void> {
  await page.goto('/login');
  await page.evaluate(({ token, user }) => {
    localStorage.setItem('cakestore_token', token);
    localStorage.setItem('cakestore_user', JSON.stringify(user));
  }, session);
}
