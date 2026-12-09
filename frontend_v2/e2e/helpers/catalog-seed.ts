import { APIRequestContext } from '@playwright/test';
import { E2E_API_URL, E2E_OTP_CAPTURE_TOKEN } from './test-accounts';

export interface E2eSeedCatalog {
  shopId: number;
  shopName: string;
  secondShopId: number;
  secondShopName: string;
  expiredShopId?: number;
  pendingKycShopId?: number;
  pendingKycShopName?: string;
  lifecycleShopId?: number;
  lifecycleShopName?: string;
  deletedShopId?: number;
  syntheticPlanId?: number;
  syntheticPlanName?: string;
  owner2Email?: string;
  expiredOwnerEmail?: string;
  truffleProductId: number;
  soldOutProductId: number;
  secondShopProductId: number;
}

export async function ensureE2eCatalogSeeded(
  request: APIRequestContext
): Promise<E2eSeedCatalog> {
  const res = await request.post(`${E2E_API_URL}/__e2e__/catalog/seed`, {
    headers: {
      'X-E2E-Otp-Token': E2E_OTP_CAPTURE_TOKEN,
    },
  });
  if (!res.ok()) {
    throw new Error(`Failed to seed E2E catalog: HTTP ${res.status()}`);
  }
  return (await res.json()) as E2eSeedCatalog;
}
