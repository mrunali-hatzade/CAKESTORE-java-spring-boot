# R-01: CakeStore Development CI Pipeline Hardening Report

**Date:** December 1, 2026  
**Repository:** `D:\PROJECTS\CAKE SAAs1`  
**Branch:** `development`  
**Status:** **COMPLETED — GITHUB CI RUN PENDING** *(Workflow hardened and all frontend + targeted backend validations verified locally; live GitHub Actions execution awaits push/PR on GitHub)*

---

## 1. Executive Summary
The CakeStore GitHub Actions workflow ([ci.yml](file:///D:/PROJECTS/CAKE%20SAAs1/.github/workflows/ci.yml)) previously ran **only a single backend test class** (`-Dtest=AdminProvisioningPostgresIntegrationTest`), skipped 95%+ of the backend test suite, lacked a Redis service container for Stage 1 distributed rate-limiting, and performed **zero** frontend validation (`lint`, TypeScript `tsc`, or `next build`).

Stage R-01 hardens `.github/workflows/ci.yml` so that every push and pull request on `main` and `development` executes:
1. **Full Backend Validation (`build-and-test`):** Java 17, `postgres:16` + `redis:7-alpine` service containers with health checks, isolated CI environment variables, full `mvn -B test` (including unit, security, Stage 0/1, Flyway, and all 4 Testcontainers PostgreSQL integration tests), Surefire failure summaries, artifact upload, and Docker image build validation.
2. **Parallel Frontend Validation (`frontend-validation`):** Node 20, `npm ci` (lockfile-enforced), `npm run lint`, `npx tsc --noEmit`, and `npm run build` (`next build`).

No hosting, deployment, Azure, Vercel, or production configurations were modified.

---

## 2. Previous CI Limitations
- **Single-Test-Class Blindspot:** `mvn test -Dtest=AdminProvisioningPostgresIntegrationTest` skipped `RetailPaymentLedgerPostgresIntegrationTest`, `BackfillExecutionPostgresIntegrationTest`, `LegacyPaymentAuditReadOnlyPostgresIntegrationTest`, `Stage0SecurityRemediationTest`, `Stage1DistributedRateLimitingTest`, and all domain/security tests.
- **No Redis Service:** No Redis 7 container existed in CI for Stage 1 (`APP_RATE_LIMIT_MODE=redis`).
- **No Frontend CI:** `frontend_v2` had no lint, TypeScript, or production build gate in CI.
- **No Timeout Limits:** Jobs lacked `timeout-minutes` bounds.

---

## 3. Files Inspected & Modified
- **Inspected:**
  - `.github/workflows/ci.yml`
  - `backend/pom.xml`
  - `backend/src/test/resources/application-test.properties`
  - `frontend_v2/package.json`, `frontend_v2/package-lock.json`, `frontend_v2/tsconfig.json`, `frontend_v2/next.config.mjs`
  - Testcontainers integration tests (`AdminProvisioningPostgresIntegrationTest`, `BackfillExecutionPostgresIntegrationTest`, `LegacyPaymentAuditReadOnlyPostgresIntegrationTest`, `RetailPaymentLedgerPostgresIntegrationTest`)
- **Modified:**
  - [ci.yml](file:///D:/PROJECTS/CAKE%20SAAs1/.github/workflows/ci.yml)
- **Created:**
  - [R-01-CI-HARDENING-REPORT.md](file:///D:/PROJECTS/CAKE%20SAAs1/docs/reports/R-01-CI-HARDENING-REPORT.md)

---

## 4. Workflow Architecture & CI Service Configuration
- **Triggers:** `push` (`main`, `development`), `pull_request` (`main`, `development`), `workflow_dispatch`.
- **Permissions:** Least-privilege `contents: read` at workflow level (`id-token: write` scoped only to existing manual `workflow_dispatch` `push-image` job).
- **Job 1 — `build-and-test` (`timeout-minutes: 30`):**
  - Services: `postgres:16` (`5432:5432`, `pg_isready` healthcheck) & `redis:7-alpine` (`6379:6379`, `redis-cli ping` healthcheck).
  - Isolated CI Env Vars: `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `SPRING_DATA_REDIS_HOST=localhost`, `SPRING_DATA_REDIS_PORT=6379`, `APP_RATE_LIMIT_MODE=redis`, `APP_RATE_LIMIT_REQUIRE_REDIS=true`, `APP_STORAGE_PROVIDER=local`, `JWT_SECRET` (CI-only dummy 256-bit key), `CORS_ALLOWED_ORIGINS=http://localhost:3000`.
  - Runs `mvn -B test` (no exclusions), publishes failed Surefire summaries to `$GITHUB_STEP_SUMMARY`, uploads `backend/target/surefire-reports/**`, and validates `docker build`.
- **Job 2 — `frontend-validation` (`timeout-minutes: 15`, parallel):**
  - Uses `actions/setup-node@v4` (Node 20, npm cache via `frontend_v2/package-lock.json`).
  - Runs `npm ci`, `npm run lint`, `npx tsc --noEmit`, and `npm run build` (`NEXT_PUBLIC_API_URL=http://localhost:8080`).
- **Existing `push-image` (`workflow_dispatch`):** Untouched except `needs: [build-and-test, frontend-validation]` so manual ACR image builds also require frontend validation to pass.

---

## 5. Local Validation Results

### Frontend Validation (Executed Locally)
| Command | Result | Notes |
|:---|:---|:---|
| `cd frontend_v2; npm run lint` | **PASSED (exit code 0)** | 0 errors; 3 pre-existing warnings (`<img>` in `admin/reviews/page.tsx` & `BakeryMap.tsx`, `useEffect` deps in `BakeryMap.tsx` & `InteractiveLocationMap.tsx`). |
| `cd frontend_v2; npx tsc --noEmit` | **PASSED (exit code 0)** | 0 TypeScript errors (`strict: true`). |
| `cd frontend_v2; npm run build` | **PASSED (exit code 0)** | Compiled successfully; 46/46 static pages generated; standalone bundle built. *(Note: Initial sandboxed runs hit transient Windows `EPERM` on `mkdir`; succeeded cleanly outside sandbox.)* |

### Backend Validation (Executed Locally)
| Command / Suite | Result | Notes |
|:---|:---|:---|
| `mvn -s ... package -DskipTests` | **PASSED** | Compiled 428 main files + 142 test files cleanly. |
| `Stage0SecurityRemediationTest` + regression (`CustomerPaymentControllerTest`, `CustomerOrderIdentitySecurityTest`, `CustomerPrivacySecurityTest`, `CustomerStorefrontGuestTrackingTest`, `GuestTrackingTest`) | **PASSED (71/71)** | 9 + 62 = 71 run, 0 failures, 0 errors. |
| `Stage1DistributedRateLimitingTest` + rate-limit regression (`RateLimitingReverseProxyTest`, `GuestTrackingRateLimitTest`, `OtpRateLimitSecurityTest`, `StageEProductionHardeningTest`) | **PASSED (53/53)** | 8 + 9 + 4 + 2 + 19 + 11 = 53 run, 0 failures, 0 errors. |
| Full `mvn -B test` + 4 `*PostgresIntegrationTest` Testcontainers classes | **NOT EXECUTED IN FULL LOCALLY / CI RUN PENDING** | Testcontainers PostgreSQL integration tests require Docker socket compatibility not active on local Windows host; full suite will execute on GitHub Actions `ubuntu-latest`. |

---

## 6. Security & Scope Confirmation
- No production secrets, Razorpay keys, Azure credentials, or production URLs are referenced in `ci.yml`.
- No deployment steps were added; Azure Container Apps and Vercel configurations were not touched.
- **Remaining Development CI Limitation:** `frontend_v2` has `"test": "node --test"` in `package.json` with 0 test files; adding frontend unit/E2E tests remains tracked under `R-03`.
