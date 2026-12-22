# CakeStore — M3 Stage 3: Live Owner Dashboard UAT Environment Readiness Report

**Mode:** Strictly Read-Only Audit  
**Verdict:** **`CONDITIONALLY READY`**  
**Summary:** Configuration targets local PostgreSQL databases (not production), and all tooling and Stage 2.3 frontend/backend checks are in place. However, **all runtime containers and servers are currently stopped**, so live Flyway migration state, financial table existence, and UAT data could not be inspected yet, and there are port/profile/external-key mismatches between `backend/.env`, `frontend_v2/.env.local`, and the isolated `e2e` profile that must be aligned before starting UAT.

---

## 1. Environment Overview

| Component | Observed Value / Status |
| :--- | :--- |
| **Java** | `17.0.17` (matches `<java.version>17</java.version>` in [backend/pom.xml](file:///d:/PROJECTS/CAKE%20SAAs1/backend/pom.xml)) |
| **Apache Maven** | `3.9.16` |
| **Spring Boot** | `3.3.2` ([backend/pom.xml](file:///d:/PROJECTS/CAKE%20SAAs1/backend/pom.xml)) |
| **Node.js** | `v24.12.0` |
| **npm** | `11.6.2` |
| **Next.js** | `14.2.5` (`output: 'standalone'` in [next.config.mjs](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/next.config.mjs)) |
| **Docker Desktop** | Running (`ServerVersion=29.4.3`), **0 running containers** |
| **Listening ports (`3000,3100,5432,5434,6379,8080,8081,8082`)** | None |

---

## 2. Backend Readiness

- **Available Spring profiles** (`backend/src/main/resources`): `application.yml` (default), `application-e2e.yml` (`e2e`), `application-prod.yml` (`prod`).
- **Health endpoint configuration** ([application.yml](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/application.yml)):
  - `management.endpoints.web.exposure.include: health,info,prometheus`
  - `management.endpoint.health.show-details: always`, `probes.enabled: true`
  - In [application-e2e.yml](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/application-e2e.yml): `management.health.redis.enabled: false`
- **Database configuration:**
  - Default (`application.yml`): `${DB_URL:jdbc:postgresql://localhost:5432/cake_platform}`, `ddl-auto: validate`, `flyway.enabled: true`.
  - E2E (`application-e2e.yml`): `${E2E_DB_URL:jdbc:postgresql://localhost:5434/cake_platform_e2e}`, `ddl-auto: validate`, `flyway.enabled: true`.
- **Redis configuration:**
  - Default (`application.yml`): `localhost:6379`, `app.rate-limit.mode: auto`, `require-redis: false`.
  - E2E (`application-e2e.yml`): `app.rate-limit.enabled: false`, `mode: in-memory`, `require-redis: false`.
- **Auth & JWT:**
  - Default (`application.yml`): `jwt.secret: ${JWT_SECRET:}`, `expiration: 86400000`.
  - E2E (`application-e2e.yml`): `E2E_JWT_SECRET` has an E2E-only default fallback.
- **Environment variable presence (values NOT exposed):**
  - Current shell session: `JWT_SECRET=False`, `DB_URL=False`, `DB_PASSWORD=False`, `E2E_DB_PASSWORD=False`, `NEXT_PUBLIC_API_URL=False`, `RESEND_API_KEY=False`, `RAZORPAY_KEY_ID=False`.
  - `backend/.env` keys all `SET`: `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `DB_POOL_MAX_SIZE`, `DB_POOL_MIN_IDLE`, `JWT_SECRET`, `JWT_EXPIRATION_MS`, `CORS_ALLOWED_ORIGINS`, `APP_ADMIN_DEFAULT_EMAIL`, `FILE_UPLOAD_DIR`, `SHOW_SQL`, `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT`, `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD`, `MAIL_FROM_ADDRESS`, `RESEND_API_KEY`, `RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET`, `RAZORPAY_WEBHOOK_SECRET`.
- **Service status:** **STOPPED** (not started during this read-only audit).

---

## 3. Frontend Readiness

- **Next.js config** ([frontend_v2/next.config.mjs](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/next.config.mjs)): `reactStrictMode: true`, `output: 'standalone'`, `staticPageGenerationTimeout: 180`.
- **Standalone server build:** `frontend_v2/.next/standalone/server.js` **exists**.
- **Environment file (`frontend_v2/.env.local`, values stripped for secrets):**
  - `NEXT_PUBLIC_API_URL=http://localhost:8080`
  - `PORT=3001`
  - `NEXT_PUBLIC_RAZORPAY_KEY_ID` = `SET`
- **Latest verified checks** (from [FINANCIAL_RECONCILIATION_STAGE_2_3_FINAL_VALIDATION.md](file:///d:/PROJECTS/CAKE%20SAAs1/FINANCIAL_RECONCILIATION_STAGE_2_3_FINAL_VALIDATION.md) and [FINANCIAL_RECONCILIATION_STAGE_2_3_COMPLETION_REPORT.md](file:///d:/PROJECTS/CAKE%20SAAs1/FINANCIAL_RECONCILIATION_STAGE_2_3_COMPLETION_REPORT.md)):
  - `npx tsc --noEmit`: 0 errors
  - `npm run lint`: exit code 0 (warnings only in unrelated files)
  - `npx vitest run --no-file-parallelism --maxWorkers=1`: **26/26 files, 123/123 tests passed**
  - `npm run build`: exit code 0 (`49/49` static pages generated)
- **Service status:** **STOPPED** (not started during this read-only audit).

---

## 4. Database Identity and Isolation

| Source | Target URL (no credentials) | Assessment |
| :--- | :--- | :--- |
| `backend/.env` | `jdbc:postgresql://localhost:5432/cake_platform` | Local DB name (not production), but **port `5432` mismatches** `cake-platform-db` (`5434->5432`). |
| `application-e2e.yml` | `jdbc:postgresql://localhost:5434/cake_platform_e2e` | Isolated local E2E DB matching `cake-platform-db` host port `5434`. |
| [docker-compose.yml](file:///d:/PROJECTS/CAKE%20SAAs1/docker-compose.yml) | `cake-platform-db` (`5434->5432`, `POSTGRES_DB=cake_platform`) | Local Docker PostgreSQL 16 container. |

- **Live DB verification (Flyway version, financial tables, UAT data):** **Cannot be executed while `cake-platform-db` is exited.** No SQL writes or migrations were run.
- **Pending migrations on disk:** Migrations exist through `V68__settlement_allocation_and_fee_attribution.sql` (V66–V68 are uncommitted; starting the backend with Flyway enabled will validate/apply them to the target DB).

---

## 5. Docker and Infrastructure Status

From `docker ps -a`:

| Container | Status | Ports |
| :--- | :--- | :--- |
| `cake-platform-db` | `Exited (255) 11 hours ago` | `0.0.0.0:5434->5432/tcp` |
| `cake-platform-redis` | `Exited (255) 11 hours ago` | `0.0.0.0:6379->6379/tcp` |
| `cake-platform-api` | `Exited (1) 11 days ago` | — |
| `jenkins` *(unrelated)* | `Exited (255) 8 weeks ago` | `0.0.0.0:8080->8080/tcp`, `50000->50000/tcp` |
| `hms-postgres` *(unrelated)* | `Exited (0) 8 hours ago` | — |
| `chemistry_coaching_db` *(unrelated)* | `Exited (0) 2 months ago` | — |
| `peaceful_cartwright` *(unrelated)* | `Exited (1) 5 months ago` | — |

- **Port conflict note:** No ports are currently bound. If `jenkins` were started later, it would conflict with the default backend port `8080`.

---

## 6. Git Working-Tree Status

- **Branch:** `development` (`0` behind, `1` ahead of `origin/development`)
- **Modified tracked files:** `61`
- **Untracked files:** `71`
- **Status:** All uncommitted M4, M5.5, Stage 1–1.3, Stage 2.0–2.3 changes are intact and preserved. No Git state changes were performed.

---

## 7. Missing Prerequisites

1. `cake-platform-db` (and `cake-platform-redis`, if using default profile) must be started.
2. Live read-only SQL verification of `flyway_schema_history`, financial tables (`sales_entries`, `sales_entry_collections`, `sales_settlement_batches`, `sales_settlement_allocations`), and synthetic UAT accounts/records must be run after DB startup.
3. Backend and frontend must be started with **aligned profile, API URL, port, and CORS origin**:
   - **Recommended for safe isolated UAT:** Spring `e2e` profile on port `8082` targeting `jdbc:postgresql://localhost:5434/cake_platform_e2e` + frontend standalone server on port `3100` built/configured with `NEXT_PUBLIC_API_URL=http://localhost:8082` (matching `app.cors.allowed-origins: http://localhost:3100`).
4. Note: `NEXT_PUBLIC_API_URL` is baked into Next.js at build time, so verify whether the existing `.next/standalone` bundle targets `http://localhost:8082` or `http://localhost:8080` before launching.

---

## 8. Security Risks

- **`backend/.env` has live-capable integration keys populated:** `RESEND_API_KEY`, `SPRING_MAIL_*`, `RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET`, and `RAZORPAY_WEBHOOK_SECRET` are all `SET` in `backend/.env`. Running UAT with the default profile risks real email/payment side effects unless confirmed to be sandbox/test-only. Using the `e2e` profile explicitly clears `razorpay.*`, `mail.resend.api-key`, and `twilio.*`.
- **`frontend_v2/.env.local` has `NEXT_PUBLIC_RAZORPAY_KEY_ID` `SET`:** Ensure payment initiation is not triggered against live keys during UAT.
- **No secrets or credentials were printed or exposed** during this audit.

---

## 9. UAT Readiness Verdict

**`CONDITIONALLY READY`**

- Local isolation is established in configuration (`cake_platform_e2e` on `localhost:5434` under `e2e` profile; no production URLs configured).
- All tooling (`Java 17.0.17`, `Maven 3.9.16`, `Node v24.12.0`, `npm 11.6.2`, `Docker 29.4.3`) and Stage 2.3 build/test validations are ready.
- UAT cannot start immediately because services are stopped, live DB schema/data could not be verified read-only, and `.env` / `.env.local` ports and external keys require alignment (use the isolated `e2e` profile rather than the default profile with `backend/.env`).

---

## 10. Recommended Next Steps (Upon Approval)

1. Start `cake-platform-db` (and confirm `cake_platform_e2e` exists).
2. Run read-only SQL checks on `cake_platform_e2e` for `flyway_schema_history`, required financial tables, and synthetic owner/dashboard data.
3. Start the backend with `--spring.profiles.active=e2e` on port `8082` (confirming `E2eDatabaseGuard` passes and `/actuator/info` reports `e2e.database = cake_platform_e2e` and `e2e.isolated = true`).
4. Ensure the standalone frontend on port `3100` targets `http://localhost:8082` (rebuild only if `.next/standalone` was built against `http://localhost:8080`).
5. Execute Stage 3 Live Owner Dashboard UAT using synthetic data only.
