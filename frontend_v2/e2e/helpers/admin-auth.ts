import { APIRequestContext } from '@playwright/test';
import { E2E_API_URL, SYNTHETIC_ADMIN } from './test-accounts';
import { StaffSession } from './owner-auth';

export async function authenticateAdmin(request: APIRequestContext): Promise<StaffSession> {
  const res = await request.post(`${E2E_API_URL}/api/auth/login`, {
    data: {
      email: SYNTHETIC_ADMIN.email,
      password: SYNTHETIC_ADMIN.password,
    },
  });
  if (!res.ok()) {
    throw new Error(`Admin login failed with HTTP ${res.status()}`);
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
