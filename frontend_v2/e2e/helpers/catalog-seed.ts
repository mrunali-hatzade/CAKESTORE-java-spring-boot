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

export interface E2eLifecycleSubscriptionSeedResult {
  operation: string;
  lifecycleShopId: number;
  tier1PlanName: string;
  tier2PlanName: string;
  queued1Id: number;
  queued1StartDate: string;
  queued1ExpiryDate: string;
  queued2Id: number;
  queued2StartDate: string;
  queued2ExpiryDate: string;
  completedPaymentId: number;
  failedPaymentId: number;
}

export interface E2eLifecycleSubscriptionResetResult {
  operation: string;
  lifecycleShopId?: number;
  deletedPayments: number;
  deletedQueuedSubscriptions: number;
}

export async function seedLifecycleSubscriptionFixtures(
  request: APIRequestContext
): Promise<E2eLifecycleSubscriptionSeedResult> {
  const res = await request.post(`${E2E_API_URL}/__e2e__/subscription-fixtures/seed`, {
    headers: {
      'X-E2E-Otp-Token': E2E_OTP_CAPTURE_TOKEN,
    },
  });
  if (!res.ok()) {
    throw new Error(`Failed to seed lifecycle subscription fixtures: HTTP ${res.status()}`);
  }
  return (await res.json()) as E2eLifecycleSubscriptionSeedResult;
}

export async function resetLifecycleSubscriptionFixtures(
  request: APIRequestContext
): Promise<E2eLifecycleSubscriptionResetResult> {
  const res = await request.post(`${E2E_API_URL}/__e2e__/subscription-fixtures/reset`, {
    headers: {
      'X-E2E-Otp-Token': E2E_OTP_CAPTURE_TOKEN,
    },
  });
  if (!res.ok()) {
    throw new Error(`Failed to reset lifecycle subscription fixtures: HTTP ${res.status()}`);
  }
  return (await res.json()) as E2eLifecycleSubscriptionResetResult;
}
