# CakeStore M4.5 — Playwright E2E Readiness & Environment Audit (READ-ONLY)

**Date:** 20 December 2026  
**Mode:** Strictly READ-ONLY (no files, databases, containers, or packages modified)  
**Readiness Verdict:** **PASS (Ready to execute once `cake-platform-db` is started, standalone static assets are copied after E2E build, and `E2E_SKIP_WEBSERVER=1` is used)**

---

## 1. Playwright Setup

- **Dependency & Version:** `@playwright/test` `^1.65.2` (CLI `Version 1.65.2`) in [package.json](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/package.json#L32).
- **Browser Binaries:** `chromium-1255`, `chromium_headless_shell-1255`, `ffmpeg-1013`, `winldd-1007` are **already installed** in `%LOCALAPPDATA%\ms-playwright`. No downloads required.
- **Configuration ([playwright.config.ts](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/playwright.config.ts)):** `testDir: './e2e/specs'`, `workers: 1`, `fullyParallel: false`, `baseURL: process.env.E2E_BASE_URL || 'http://localhost:3100'`, HTML + list reporters, trace on first retry, screenshot/video on failure.
- **Scripts (`package.json`):** `test:e2e` (`playwright test`), `test:e2e:report` (`playwright show-report`).

---

## 2. Existing E2E Coverage

- **31 files under `frontend_v2/e2e/`**, including auth helpers (`owner-auth.ts`, `admin-auth.ts`, `customer-auth.ts`, `test-accounts.ts`, `readiness.mjs`) and 22 spec files.
- **Subscription-related specs:**
  - `e2e/specs/owner-dashboard.spec.ts` — covers unauthenticated redirect and `SYNTHETIC_EXPIRED_OWNER` dashboard lock on `/dashboard/owner/products` while `/dashboard/owner/subscription` remains accessible.
  - `e2e/specs/admin-subscriptions.spec.ts` — covers `/admin/plans` creation/validation.
  - `e2e/specs/owner-tenant-isolation.spec.ts` — covers product/order isolation (not `/api/owner/subscriptions/*`).
- **Missing E2E coverage for M4:** No spec currently tests `/dashboard/owner/subscription` for current plan/dates, cancel, `Pending Cancellation` banner/header badge, `Resume Subscription`, queued plan(s) display, `SUSPENDED` restrictions, payment history/`failureReason`/invoice download, or cross-tenant subscription isolation.

---

## 3. E2E Environment Configuration

- **Backend `e2e` profile ([application-e2e.yml](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/application-e2e.yml)):**
  - Port: `8082`.
  - Database: `${E2E_DB_URL:jdbc:postgresql://localhost:5434/cake_platform_e2e}` (`E2E_DB_USERNAME`, `E2E_DB_PASSWORD` via env vars; no secrets hardcoded).
  - External safeguards: Razorpay keys blank/mocked (`isAllowedMockEnvironment()`), SMS logged (`log-payloads: true`), Resend/Twilio unconfigured, synthetic accounts seeded by [E2eAccountProvisioner.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/config/e2e/E2eAccountProvisioner.java).
- **Redis:** `cake-platform-redis` is **Up (healthy)** on `0.0.0.0:6379`.
- **Frontend:** Targets `http://localhost:8082` via `NEXT_PUBLIC_API_URL=http://localhost:8082` baked at `npm run build` time, served on port `3100` via Next.js standalone server (`output: 'standalone'` in [next.config.mjs](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/next.config.mjs#L4)).

---

## 4. Database Isolation Assessment

- **`E2eDatabaseGuard` + `e2e/helpers/readiness.mjs`:**
  - Enforces `E2E_DB_URL` targets `cake_platform_e2e` (never `cake_platform` or production).
  - `/actuator/info` must confirm `e2e.profileActive === true`, `e2e.database === 'cake_platform_e2e'`, `e2e.isolated === true`.
- **Docker DB status:** `cake-platform-db` (`0.0.0.0:5434->5432/tcp`) is currently **Exited (255)** and must be started (`docker start cake-platform-db`) before starting the `e2e` backend.

---

## 5. Port Availability

Verified via `netstat -ano`:
- **Port `8082` (E2E backend):** Free.
- **Port `3100` (E2E frontend):** Free.
- **Port `5434` (E2E PostgreSQL):** Free (will be bound when `cake-platform-db` starts).
- **Port `6379` (Redis):** Listening (`cake-platform-redis` Up).

---

## 6. M4 Subscription Journey Test Matrix

| # | Scenario | Existing Coverage | Synthetic Data | Setup & Cleanup | Expected UI State | Expected API Response |
|---|---|---|---|---|---|---|
| 1 | Owner login & subscription page | Partial (`owner-dashboard.spec.ts`) | `SYNTHETIC_OWNER` | Login via `loginAsOwner` | `/dashboard/owner/subscription` loads without lock | `GET /api/owner/subscriptions/current` → `200` |
| 2 | Current plan & expiry display | None (E2E) | `SYNTHETIC_OWNER` (`ACTIVE`) | Seeded by `E2eAccountProvisioner` | Plan name, price, `Started:`, `Expires:`, `days remaining` | `GET /api/owner/subscriptions/current` → `200` (`ACTIVE`, `startDate`, `expiryDate`) |
| 3 | Pending cancellation indicator | None (E2E) | `SYNTHETIC_OWNER` or `e2e-lifecycle-owner` | `POST /cancel`; cleanup via `POST /resume` | Amber banner, `Pending Cancellation` badge in card & header | `POST /api/owner/subscriptions/cancel` → `200` (`cancelledAt` set) |
| 4 | Resume subscription | None (E2E) | Cancelled `ACTIVE` owner | Click `Resume Subscription` | `Active Plan` badge, success notice, `expiryDate` preserved | `POST /api/owner/subscriptions/resume` → `200` (`cancelledAt: null`) |
| 5 | Queued plan display | None (E2E) | `e2e-lifecycle-owner` + different plan | Initiate + verify mock payment (`simulated_test_sig`) | `Upcoming Scheduled Plan` card, `Scheduled` badge, `Effective Start` | `GET /api/owner/subscriptions/queued` → `200` (`[PENDING]`) |
| 6 | Multiple queued plans | None (E2E) | `e2e-lifecycle-owner` + 2 different/chained plans | Verify 2nd plan purchase; reset/cleanup | Chronological list ordered by `startDate ASC` | `GET /api/owner/subscriptions/queued` → `200` (ordered list) |
| 7 | Expired subscription dashboard locking | **Present** (`owner-dashboard.spec.ts`) | `SYNTHETIC_EXPIRED_OWNER` | Seeded as `EXPIRED` | Lock overlay on `/products`; `/subscription` & `/orders` accessible | `GET /api/owner/products` → `403`; `/subscription` renders |
| 8 | Suspended shop payment restrictions | None (E2E) | `e2e-lifecycle-owner` | Admin `PATCH .../status` `SUSPENDED`; restore `ACTIVE` in `finally` | `Bakery Account Suspended` banner, `Renewal Blocked (Suspended)` disabled, `Cancel Subscription` enabled | `POST .../initiate-subscription` → `403`; `POST .../cancel` → `200` |
| 9 | Payment history & invoice access | None (E2E) | Owner with `COMPLETED` / `FAILED` payments | Load `/subscription`, click `PDF Invoice` | Paginated table, `Completed`/`Failed` badges, `failureReason`, PDF download | `GET /api/owner/payments` → `200`; `GET .../invoice` → `200 application/pdf` |
| 10 | Cross-tenant subscription access rejection | None (E2E) | `SYNTHETIC_OWNER` & `SYNTHETIC_SECOND_OWNER` | Compare `/current` & `/queued` with both JWTs | Owner B sees only own subscription/queued/payments | Tenant-isolated `200` / `204` / `[]` |

---

## 7. Blockers / Prerequisites

1. **`cake-platform-db` container is stopped:** Must run `docker start cake-platform-db` before starting the E2E backend.
2. **Standalone static assets missing (`frontend_v2/.next/standalone/.next/static` = `False`):** After building with `NEXT_PUBLIC_API_URL=http://localhost:8082`, `.next/static` and `public` must be copied into `.next/standalone` and `.next/standalone/.next/static`.
3. **`playwright.config.ts` `webServer` command:** Uses `next start`, which is incompatible with `output: 'standalone'`. Must launch standalone `server.js` on port `3100` and pass `E2E_SKIP_WEBSERVER=1` to Playwright.
4. **No dedicated `SUSPENDED` seeded account in `E2eAccountProvisioner`:** Journey 8 should suspend/restore `e2e-lifecycle-owner` in a `try/finally` block via `SYNTHETIC_ADMIN`.

---

## 8. Exact Recommended Commands for Next Execution Stage

```powershell
# 1. Start E2E database container
docker start cake-platform-db

# 2. Build frontend targeting isolated E2E backend (port 8082) & copy standalone assets
Push-Location frontend_v2
$env:NEXT_PUBLIC_API_URL = "http://localhost:8082"
npm run build
Copy-Item -Recurse -Force public .next\standalone\public
New-Item -ItemType Directory -Force .next\standalone\.next | Out-Null
Copy-Item -Recurse -Force .next\static .next\standalone\.next\static
Pop-Location

# 3. Start isolated E2E backend on port 8082 (with E2E_DB_URL / E2E_DB_USERNAME / E2E_DB_PASSWORD set)
mvn -f backend/pom.xml spring-boot:run "-Dspring-boot.run.profiles=e2e" "-Dspring-boot.run.arguments=--server.port=8082"

# 4. Start standalone frontend on port 3100
$env:PORT = "3100"; node frontend_v2/.next/standalone/server.js

# 5. Verify readiness & run Playwright E2E
Push-Location frontend_v2
$env:E2E_SKIP_WEBSERVER = "1"
$env:NEXT_PUBLIC_API_URL = "http://localhost:8082"
node e2e/helpers/readiness.mjs
npm run test:e2e
Pop-Location
```

---

## 9. Readiness Verdict: **PASS**
All Playwright binaries, isolated E2E guards, synthetic accounts, and ports are ready; proceed to M4.5 E2E execution upon approval.
