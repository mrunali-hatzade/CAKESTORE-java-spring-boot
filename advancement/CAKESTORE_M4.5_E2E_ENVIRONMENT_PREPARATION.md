# CakeStore M4.5 — Isolated E2E Environment Preparation

**Date:** 20 December 2026  
**Mode:** Inspection & Preparation Only (no servers started, no migrations run, no Playwright executed, no files modified)

---

## 1. Database Isolation Verification

- **[application-e2e.yml](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/application-e2e.yml):**
  - `spring.datasource.url`: `${E2E_DB_URL:jdbc:postgresql://localhost:5434/cake_platform_e2e}`
  - `spring.datasource.username`: `${E2E_DB_USERNAME:postgres}`
  - `spring.datasource.password`: `${E2E_DB_PASSWORD:...}` (sourced from environment variable; never printed)
  - `spring.jpa.hibernate.ddl-auto: validate`
  - `spring.flyway.enabled: true`, `locations: classpath:db/migration`
- **[E2eDatabaseGuard.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/config/E2eDatabaseGuard.java):**
  - Annotated `@Configuration @Profile("e2e")`.
  - Fail-closes both `@PostConstruct validateOnStartup()` and `@Primary FlywayMigrationStrategy` via `verifyIsolatedE2eDatabase(...)`, rejecting `cake_platform` or any non-`cake_platform_e2e` database.
  - Exposes `/actuator/info` details: `e2e.profileActive = true`, `e2e.database = "cake_platform_e2e"`, `e2e.isolated = true`.

---

## 2. Migration Status (`cake_platform_e2e`)

Read-only `psql` inspection on `cake_platform_e2e`:
- **Public tables:** `65` tables present.
- **Flyway schema history:** Latest applied migration is **`V65`** (`manual pos domain foundation`, `success = t`), preceded by `V64` (`unified sales ledger foundation`, `t`), `V63` (`t`), `V62` (`t`), `V61` (`t`).
- **Pending migrations:** **None** (schema is up to date with `V1`–`V65`).

---

## 3. Synthetic Account Status (`cake_platform_e2e`)

Read-only `psql` query confirmed **19** `@e2e.cakestore.test` accounts already exist:
- **Admin:** `e2e-admin@e2e.cakestore.test` (`ADMIN`, `ACTIVE`)
- **Owners (6):** `e2e-owner@e2e.cakestore.test`, `e2e-owner2@e2e.cakestore.test`, `e2e-expired-owner@e2e.cakestore.test`, `e2e-lifecycle-owner@e2e.cakestore.test`, `e2e-pending-kyc-owner@e2e.cakestore.test`, `e2e-deleted-owner@e2e.cakestore.test`
- **Customers (12):** `e2e-cancel`, `e2e-cust`, `e2e-integrity-ref`, `e2e-isolation`, `e2e-lifecycle`, `e2e-own-ref`, `e2e-own-rej`, `e2e-paid-ref`, `e2e-rej-ref`, `e2e-sec-ref`, `e2e-track`, `e2e-unpaid-ref`

---

## 4. External-Service Safeguards (`application-e2e.yml`)

- **Razorpay:** `razorpay.key-id: ""`, `key-secret: ""`, `webhook-secret: ""` (uses non-prod mock order + `"simulated_test_sig"`).
- **Email / SMS:** `mail.resend.api-key: ""`, `twilio.account-sid: ""`, `auth-token: ""`, `phone-number: ""`, `app.sms.log-payloads: false`.
- **Redis & Rate Limiting:** `app.rate-limit.enabled: false`, `mode: in-memory`, `require-redis: false`, `management.health.redis.enabled: false` (local `cake-platform-redis` on `6379` is also healthy).
- **CORS & Storage:** `app.cors.allowed-origins: http://localhost:3100`, `app.storage.provider: local`, `file.upload-dir: ./target/e2e-uploads`.

---

## 5. Frontend Standalone Build Instructions

Confirmed `frontend_v2/public`, `frontend_v2/.next/static`, and `frontend_v2/.next/standalone/server.js` exist (`next.config.mjs` uses `output: 'standalone'`). Run when ready:

```powershell
Push-Location frontend_v2
$env:NEXT_PUBLIC_API_URL = "http://localhost:8082"
npm run build
Copy-Item -Recurse -Force public .next\standalone\public
New-Item -ItemType Directory -Force .next\standalone\.next | Out-Null
Copy-Item -Recurse -Force .next\static .next\standalone\.next\static
Pop-Location
```

---

## 6. Backend Startup Instructions (Port 8082, `e2e` Profile)

```powershell
$env:E2E_DB_URL = "jdbc:postgresql://localhost:5434/cake_platform_e2e"
$env:E2E_DB_USERNAME = "postgres"
$env:E2E_DB_PASSWORD = "<YOUR_E2E_DB_PASSWORD>"
mvn -f backend/pom.xml spring-boot:run "-Dspring-boot.run.profiles=e2e" "-Dspring-boot.run.arguments=--server.port=8082"
```

---

## 7. Readiness Checks

1. `Invoke-RestMethod http://localhost:8082/actuator/health` → `status: "UP"`
2. `Invoke-RestMethod http://localhost:8082/actuator/info` → `e2e.profileActive: true`, `e2e.database: "cake_platform_e2e"`, `e2e.isolated: true`
3. Start standalone frontend:
   ```powershell
   $env:PORT = "3100"; node frontend_v2/.next/standalone/server.js
   ```
4. Run readiness script:
   ```powershell
   Push-Location frontend_v2
   $env:E2E_SKIP_WEBSERVER = "1"
   $env:NEXT_PUBLIC_API_URL = "http://localhost:8082"
   node e2e/helpers/readiness.mjs
   Pop-Location
   ```

---

## 8. Blockers

- **None** for environment configuration (`cake_platform_e2e` is at `V65` with all 19 synthetic accounts; ports `8082` and `3100` are free; `cake-platform-db` and `cake-platform-redis` are running). Only the E2E build/copy step and server startup remain upon approval.

---

## 9. Exact Next Execution Commands (Upon Approval)

After completing Sections 5–7:
```powershell
Push-Location frontend_v2
$env:E2E_SKIP_WEBSERVER = "1"
$env:NEXT_PUBLIC_API_URL = "http://localhost:8082"
npm run test:e2e
Pop-Location
```
