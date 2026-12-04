#!/usr/bin/env node

const FRONTEND_URL = process.env.E2E_BASE_URL || 'http://localhost:3100';
const BACKEND_URL = process.env.NEXT_PUBLIC_API_URL || 'http://localhost:8082';
const DB_URL = process.env.E2E_DB_URL || 'jdbc:postgresql://localhost:5434/cake_platform_e2e';

function assertSafeE2eConfig() {
  if (!DB_URL.endsWith('/cake_platform_e2e') && !DB_URL.includes('/cake_platform_e2e?')) {
    throw new Error(
      `[E2E_READINESS_BLOCKED] E2E_DB_URL must target cake_platform_e2e. Found: ${DB_URL}`
    );
  }
  if (!BACKEND_URL.includes(':8082')) {
    console.warn(`[E2E_READINESS_WARN] Expected dedicated E2E backend port 8082, got ${BACKEND_URL}`);
  }
}

async function checkEndpoint(name, url) {
  const res = await fetch(url);
  if (!res.ok) {
    throw new Error(`${name} responded with HTTP ${res.status} at ${url}`);
  }
  return res;
}

async function checkBackendE2eIdentity() {
  const healthRes = await checkEndpoint('Backend Health', `${BACKEND_URL}/actuator/health`);
  const health = await healthRes.json();
  if (health?.status !== 'UP') {
    throw new Error(`Backend health status is '${health?.status}', expected 'UP'`);
  }

  const infoRes = await checkEndpoint('Backend Info', `${BACKEND_URL}/actuator/info`);
  const info = await infoRes.json();
  if (
    info?.e2e?.profileActive !== true ||
    info?.e2e?.database !== 'cake_platform_e2e' ||
    info?.e2e?.isolated !== true
  ) {
    throw new Error(
      '[E2E_READINESS_BLOCKED] Backend is NOT running with isolated e2e profile on cake_platform_e2e.'
    );
  }
}

async function main() {
  assertSafeE2eConfig();
  await checkEndpoint('Frontend', FRONTEND_URL);
  await checkBackendE2eIdentity();
  console.log(
    `[E2E_READINESS_OK] Frontend (${FRONTEND_URL}) and isolated E2E Backend (${BACKEND_URL}, db=cake_platform_e2e) are verified.`
  );
}

main().catch((err) => {
  console.error(err.message || err);
  process.exit(1);
});
