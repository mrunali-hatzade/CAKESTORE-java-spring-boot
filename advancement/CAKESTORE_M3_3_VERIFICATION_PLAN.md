# CakeStore M3.3 — Verification & Regression Execution Plan (READ-ONLY)

**Date:** 18 December 2026  
**Baseline:** M2 (`6d6d6ed`) + M3.1 + M3.1.1 + M3.2  
**Mode:** Planning Only — No source files modified, no tests executed yet.

---

## 1. Execution Readiness Assessment
- **Docker:** `29.4.3` available (PostgreSQL Testcontainers ready).
- **Backend:** `mvn -B test` ready (outside sandbox).
- **Frontend:** `npx tsc --noEmit`, `npm run lint`, `npm test`, `npm run test:unit`, `npm run build` ready.
- **Playwright E2E:** `playwright.config.ts` (`baseURL: http://localhost:3100`, `NEXT_PUBLIC_API_URL: http://localhost:8082`, `e2e` Spring profile on `cake_platform_e2e`).

---

## 2. Part A — Frontend Improvements (To Implement in M3.3)
1. **Shop-Timezone-Aware Default Date (`UnifiedDailySalesSection.tsx`):**
   - Read `shop?.timezone` from `useOwner()` (falling back to `'Asia/Kolkata'`) and compute `new Intl.DateTimeFormat('en-CA', { timeZone: shopTz }).format(new Date())` instead of browser-local `new Date().toLocaleDateString('en-CA')`.
2. **Stale API Response Prevention (`UnifiedDailySalesSection.tsx`):**
   - Add `const fetchSeqRef = useRef(0);` in `loadDashboard`: increment `const seq = ++fetchSeqRef.current;` before `await dailyDashboardApi.getDailyDashboard(...)`, and ignore state updates if `seq !== fetchSeqRef.current`.

---

## 3. Exact Proposed Commands & Matrices

### Backend (`backend/`)
- Targeted: `mvn -B test "-Dtest=OwnerDailyDashboardServiceTest,SalesLedgerServiceIntegrationTest,ManualPosServiceIntegrationTest,OwnerSalesLedgerControllerTest,OwnerPosControllerTest,OwnerRefundControllerTest,DelayedPaymentConfirmationRegressionTest"`
- Full Suite: `mvn -B test`
- **Covers:** Reconciled vs. unreconciled orders, no duplicate sales, COD pending & partial collections, partial/full refunds, over-refund discrepancies, correction reversals, POS mixed collections, payout-date settlement, timezone boundaries, `ACTIVE`/`EXPIRED`/`SUSPENDED` access, tenant isolation.

### Frontend (`frontend_v2/`)
- `npx tsc --noEmit`
- `npm run lint`
- `npm test` (`node --test`)
- `npm run test:unit` (Vitest, including new stale-response & shop-timezone tests in `UnifiedDailySalesSection.spec.tsx`)
- `npm run build`

### Playwright E2E (`frontend_v2/`, isolated `e2e` profile)
- Start backend: `mvn spring-boot:run -Dspring-boot.run.profiles=e2e` (port `8082`, `cake_platform_e2e`)
- Start frontend: `NEXT_PUBLIC_API_URL=http://localhost:8082 npm run start -- -p 3100`
- Run: `npm run test:e2e` (synthetic data only; no real payments, refunds, payouts, or notifications).

---

## 4. Known Limitations & Blockers
- `ActuatorSecurityHardeningTest.testAnonymousAccessToHealthPermitted` requires local Redis for `200` (returns `503` without Redis).
- Live Playwright E2E requires starting both isolated `e2e` backend (`8082`) and frontend (`3100`) servers.

---

## 5. Recommended Execution Order & Recommendation
1. Implement Part A (`UnifiedDailySalesSection.tsx` shop-timezone default + `fetchSeqRef` stale-response guard) + unit tests.
2. Run Backend targeted + full `mvn -B test`.
3. Run Frontend `tsc --noEmit`, `lint`, `npm test`, `npm run test:unit`, `npm run build`.
4. Run Playwright E2E (if isolated `e2e` servers are started).

**Recommendation:** **GO** — Ready for M3.3 execution upon your explicit authorization.
