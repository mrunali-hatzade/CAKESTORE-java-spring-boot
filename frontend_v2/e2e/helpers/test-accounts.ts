export const E2E_API_URL = process.env.NEXT_PUBLIC_API_URL || 'http://localhost:8082';
export const E2E_OTP_CAPTURE_TOKEN =
  process.env.E2E_OTP_CAPTURE_TOKEN || 'e2e-local-otp-capture-token';

export const SYNTHETIC_ADMIN = {
  email: process.env.E2E_ADMIN_EMAIL || 'e2e-admin@e2e.cakestore.test',
  password: process.env.E2E_ADMIN_PASSWORD || 'E2eAdminPass!2026',
};

export const SYNTHETIC_OWNER = {
  email: process.env.E2E_OWNER_EMAIL || 'e2e-owner@e2e.cakestore.test',
  password: process.env.E2E_OWNER_PASSWORD || 'E2eOwnerPass!2026',
};

export const SYNTHETIC_SECOND_OWNER = {
  email: 'e2e-owner2@e2e.cakestore.test',
  password: process.env.E2E_OWNER_PASSWORD || 'E2eOwnerPass!2026',
};

export const SYNTHETIC_EXPIRED_OWNER = {
  email: 'e2e-expired-owner@e2e.cakestore.test',
  password: process.env.E2E_OWNER_PASSWORD || 'E2eOwnerPass!2026',
};

let phoneCounter = Math.floor(Date.now() % 90000);

export function nextSyntheticCustomerPhone(): string {
  phoneCounter = (phoneCounter + 1) % 90000;
  return `99900${String(10000 + phoneCounter).slice(-5)}`;
}
