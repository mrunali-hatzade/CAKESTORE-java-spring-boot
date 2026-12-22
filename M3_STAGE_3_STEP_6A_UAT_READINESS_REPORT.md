# CakeStore — M3 Stage 3 Step 6A: E2E UAT Readiness Restoration Report

**Status:** **`READY FOR LIVE BROWSER UAT`**  
**Target Database:** `cake_platform_e2e` (`localhost:5434`, Flyway **V68**)  
**Backend:** `http://localhost:8082` (`e2e` profile, untouched / not restarted)  
**Frontend:** `http://localhost:3100` (runtime env override `NEXT_PUBLIC_API_URL=http://localhost:8082`)

---

## 1. Temporary E2E Owner Credentials

- **Exact user IDs updated (`UPDATE 2`):**
  - `id = 255` (`uat-m3-owner-a@e2e.cakestore.test`)
  - `id = 256` (`uat-m3-owner-b@e2e.cakestore.test`)
- **Method:** Generated a fresh temporary synthetic password, hashed with `BCryptPasswordEncoder(10)` (`spring-security-crypto-6.2.4.jar`), and updated `password_hash` **only** inside a `BEGIN; ... COMMIT;` transaction guarded by `current_database() = 'cake_platform_e2e'` and exact `(id, email)` match.
- **No other columns modified:** `email`, `role` (`SHOP_OWNER`), `status` (`ACTIVE`), `is_deleted` (`false`), shop ownership, and subscriptions remain unchanged.
- **Authentication verification:**
  - `POST http://localhost:8082/api/auth/login` for Owner A → **`AUTH_A_OK=True`**
  - `POST http://localhost:8082/api/auth/login` for Owner B → **`AUTH_B_OK=True`**
- **Credential hygiene:** Plaintext password, BCrypt hash, and JWTs were **never** printed, committed, or written into any report. Temporary session file is stored solely in conversation scratch space for the authorized Step 6 browser UAT session and should be deleted when Step 6 finishes.

---

## 2. Frontend Startup & API Target Verification

- **Configuration check:** Inspected `frontend_v2/.next/standalone/.next/static/chunks` (no baked `8080`/`8082` chunks present). Left `frontend_v2/.env.local` completely untouched.
- **Startup command:**
  ```powershell
  $env:NEXT_PUBLIC_API_URL="http://localhost:8082"; $env:PORT="3100"; npx next dev -p 3100
  ```
- **Runtime evidence:**
  - `▲ Next.js 14.2.5`, `Local: http://localhost:3100`, `Ready in 7.8s`
  - `GET http://localhost:3100/login` → **`HTTP 200`** (`Compiled /login in 9.5s`)
- **API target:** Runtime process environment sets `NEXT_PUBLIC_API_URL=http://localhost:8082` (overrides `.env.local` without editing any file; matches `application-e2e.yml` CORS origin `http://localhost:3100`).

---

## 3. Backend & Database Isolation Evidence

- **`GET http://localhost:8082/actuator/info`:**
  - `{"e2e":{"database":"cake_platform_e2e","isolated":true,"profileActive":true}}`
- **`GET http://localhost:8082/actuator/health`:**
  - `status`: **`UP`**, `db`: **`UP`** (`PostgreSQL`, `isValid()`), `livenessState`: **`UP`**, `readinessState`: **`UP`**.
- **Database identity:** `current_database() = cake_platform_e2e`, `current_user = postgres`.
- **Unchanged database counts:** `users = 256`, `shops = 8`, `orders = 145`, `sales_entries = 7`, `sales_entry_collections = 9`, `sales_ledger_adjustments = 3`, `sales_settlement_batches = 5`, `sales_settlement_allocations = 5`.

---

## 4. Safety Confirmation

- Zero production or `hms-postgres` (`5432`) access.
- Zero schema changes, Flyway migrations, source-code edits, or Git operations.
- Zero changes to synthetic financial data or users other than `id IN (255, 256)`.
- Backend and database were **not** restarted.

Stopping here as instructed — awaiting authorization to run Step 6 Live Browser UAT.
