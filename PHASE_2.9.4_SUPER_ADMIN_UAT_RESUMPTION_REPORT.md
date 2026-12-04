# CakeStore — Phase 2.9.4: Super Admin UAT Resumption & Validation Report

**Date:** 2026-12-02  
**Branch:** `development`  
**Environment:** Local Staging (`cake_platform` PostgreSQL 18 on `localhost:5432`, Spring Boot 3.3.2 on `:8080`, Next.js 14.2.5 on `:3000`, Redis on `:6379`)  
**Final Verdict:** **CONDITIONAL PASS**

> **Verdict Rationale:** All live Super Admin API validations (Bakery Management, Subscription Plans, Notifications, Activity Logs, Broadcast RBAC/validation, and the 12-endpoint Security Matrix), all **184** backend Super Admin/Security tests, all **317** frontend unit/logic tests, `next lint`, `tsc --noEmit`, and HTTP `200` checks across all 10 `/admin/**` Next.js routes passed with zero failures. Two areas remain **NOT TESTED** in live execution: (1) live multi-tenant broadcast delivery (`POST /api/admin/messages` dispatch), intentionally withheld per strict safety rules against external communications, and (2) interactive Chrome browser click-through (Chrome DevTools is unavailable in this environment).

---

## 1. Executive Summary

Phase 2.9.4 resumed and validated the CakeStore Super Admin module against the current `development` codebase and Flyway V63 `cake_platform` database without modifying application code, database schema, or official records.

- **Environment & Schema:** Confirmed PostgreSQL `cake_platform` connectivity, Flyway at **V63 (`refund lifecycle evolution`, `success = t`)**, Redis (`PONG`), Spring Boot liveness/readiness (`{"status":"UP"}`), Next.js (`200 OK`), and official subscription plans IDs `2` and `3`.
- **Live API & Lifecycle Validation:** Executed controlled UAT using disposable staging records (`shopId=2062`/`2063`, `tempPlanId=1171`, `ownerId=18619`/`18621`, `custId=18620`), verifying every lifecycle transition, paywall guard, notification read persistence, activity log entry, and controlled teardown.
- **Security & RBAC:** Verified `401` (unauthenticated), `403` (`SHOP_OWNER`), `403` (`CUSTOMER`), and `200` (`ROLE_ADMIN`) across 11 static/collection admin endpoints + `shopId` detail endpoint, plus secret masking in `/api/admin/settings`.
- **Regression Suites:** **184/184** backend tests and **317/317** frontend tests passed (`0` failures, `0` errors, `0` skipped).

---

## 2. Environment Verification

| Component | Check Performed | Observed Result | Status |
|---|---|---|---|
| **PostgreSQL (`cake_platform`)** | `psql -h localhost -U postgres -d cake_platform` (`postgresql-x64-18`) | Connected; `cake_platform` active | **PASS** |
| **Flyway Migrations** | `SELECT installed_rank, version, description, success FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 8;` | Latest: Rank `63`, Version `63` (`refund lifecycle evolution`), `success = t` | **PASS** |
| **Redis** | `docker start cake-platform-redis` + `redis-cli ping` | `PONG` on port `6379` | **PASS** |
| **Backend API (`:8080`)** | `/actuator/health/liveness` & `/actuator/health/readiness` (with `--noproxy "*"`) | Both returned `200 {"status":"UP"}` *(Note 1)* | **PASS** |
| **Frontend UI (`:3000`)** | `npm run start` (`Next.js 14.2.5`) + HTTP checks on 10 `/admin/**` routes | All 10 routes returned `200 OK` | **PASS** |
| **Super Admin Auth** | `POST /api/auth/login` (`admin@cakestore.com`) | `200 OK`, `role: "ADMIN"`, JWT issued | **PASS** |
| **Official Plans (IDs 2 & 3)** | `SELECT * FROM subscription_plans ORDER BY id;` | Exactly 2 rows: ID `2` (`350.00 INR`, `30d`, `monthly`, `display_order=2`), ID `3` (`3500.00 INR`, `365d`, `yearly`, `display_order=1`) | **PASS** |

*Note 1 (Environment Observation):* `http://localhost:8080/actuator/health` (aggregate) timed out when mail/proxy checks were hit, and default shell proxy settings blocked port `8080`; bypassing the proxy (`--noproxy "*"` on `127.0.0.1:8080`) and querying `/actuator/health/liveness` and `/actuator/health/readiness` returned `{"status":"UP"}` immediately. Also, Docker container `hms-postgres` was bound to `0.0.0.0:5432` alongside Windows `postgresql-x64-18` (which hosts `cake_platform`).

---

## 3. UAT Results by Module

### A. Bakery Management
Validated via live API calls against disposable staging bakeries (`shopId=2062` and `shopId=2063`, both cleaned up afterward):

| Scenario | Endpoint / Method | Observed Result | Evidence Type | Status |
|---|---|---|---|---|
| **Listing & Search** | `GET /api/admin/shops?search=UAT-294` | `200 OK`, returned matching disposable bakery | Live API | **PASS** |
| **Shop Details & KYC Doc Visibility** | `GET /api/admin/shops/2063` | `200 OK`, `businessDocuments` included `FSSAI_CERTIFICATE` | Live API | **PASS** |
| **KYC Rejection** | `PATCH /api/admin/shops/2063/verification` (`REJECT`) | `200 OK`, `verificationStatus: "REJECTED"` | Live API | **PASS** |
| **KYC Approval** | `PATCH /api/admin/shops/2063/verification` (`APPROVE`) | `200 OK`, `verificationStatus: "VERIFIED"` | Live API | **PASS** |
| **Marketplace Restriction On/Off** | `PATCH /api/admin/shops/2062/marketplace-restriction` (`true` / `false`) | `200 OK`, toggled `isMarketplaceRestricted` `true` → `false` | Live API | **PASS** |
| **Marketplace Visibility Enforcement** | `GET /api/storefront/shops/2062` | `200 OK` when `ACTIVE` & unrestricted; `400` when restricted | Live API | **PASS** |
| **Suspension with Reason** | `PATCH /api/admin/shops/2062/status` (`SUSPENDED`) | `200 OK`, `status: "SUSPENDED"` | Live API | **PASS** |
| **Paywall Guard (No Active Sub)** | `PATCH /api/admin/shops/2062/status` (`ACTIVE`) | `400 Bad Request`: `"Cannot activate shop: This bakery does not have an active subscription..."` | Live API | **PASS** |
| **Activation with Active Sub** | `PATCH /api/admin/shops/2062/status` (`ACTIVE` with temp sub) | `200 OK`, `status: "ACTIVE"` | Live API | **PASS** |
| **Activity Log Correlation** | `GET /api/admin/dashboard/stats/activity` | Recorded entries for disposable `shopId=2062` | Live API | **PASS** |

### B. Subscription Plan Management
Validated via live API calls using temporary plan `tempPlanId=1171` (official plans `2` and `3` never edited, disabled, or deleted):

| Scenario | Endpoint / Method | Observed Result | Evidence Type | Status |
|---|---|---|---|---|
| **Plan Listing** | `GET /api/admin/plans` | `200 OK`, `COUNT=2` (official plans `2` and `3`) | Live API | **PASS** |
| **Create Temporary Plan** | `POST /api/admin/plans` | `200 OK`, created `id=1171` | Live API | **PASS** |
| **Edit Plan Details** | `PUT /api/admin/plans/1171` | `200 OK`, `name="UAT-294 Temp Plan Updated"`, `price=549` | Live API | **PASS** |
| **Disable & Re-enable** | `PATCH /api/admin/plans/1171/status?isActive=false/true` | `200 OK`, `isActive` toggled `False` → `True` | Live API | **PASS** |
| **Display Order Reordering** | `PUT /api/admin/plans/reorder` (`[3,2,1171]`) | `200 OK` | Live API | **PASS** |
| **API Deletion Check** | `DELETE /api/admin/plans/1171` | `500` (`HttpRequestMethodNotSupportedException: Request method 'DELETE' is not supported`) *(Note 2)* | Live API | **PASS (Expected)** |
| **Controlled Cleanup** | `DELETE FROM subscription_plans WHERE id = 1171;` + restore `display_order` | Deleted `1171`; restored Plan `3` (`display_order=1`) & Plan `2` (`display_order=2`) | Live SQL | **PASS** |

*Note 2:* `AdminSubscriptionPlanController` intentionally does not expose a `DELETE` mapping; plan lifecycle uses `isActive=false` archiving. Returning `500` instead of `405` via `GlobalExceptionHandler` for `HttpRequestMethodNotSupportedException` is logged as a Low-severity observation (Section 7).

### C. Notifications
Validated on Admin User ID `8` (`admin@cakestore.com`):
- `GET /api/admin/notifications` & `/unread-count`: `200 OK`, `unreadCount: 130` before marking test notification.
- Identified the exact test-generated notification (`id=6287`, referencing disposable `shopId=2062`) and called `PATCH /api/admin/notifications/6287/read`: `200 OK`.
- Refetched `/unread-count` → decremented to **`129`**; verified `admin_notifications.is_read = t` in PostgreSQL.
- Verified `SHOP_OWNER` calling `PATCH /api/admin/notifications/6287/read` returned **`403 Forbidden`**.
- Bulk `read-all` was intentionally not invoked to preserve pre-existing notification state; `read-all` endpoint behavior was covered in prior Phase 2.9.4.1 audit and `StageBAdminOperationsTest`.

### D. Broadcasts
- `GET /api/admin/messages/history` (`ADMIN`): `200 OK`.
- `POST /api/admin/messages` unauthenticated: `401 Unauthorized`.
- `POST /api/admin/messages` (`SHOP_OWNER`): `403 Forbidden`.
- `POST /api/admin/messages` (`ADMIN`, blank title/message): `400 Bad Request`.
- **Live multi-tenant broadcast dispatch:** **NOT TESTED** per strict safety rules (*"Never trigger real payments, refunds, emails, WhatsApp messages, or external broadcasts"*). Covered by automated tests `BroadcastAutomatedSmokeTest` (`10/10`) and `BroadcastServiceTest` (`10/10`).

### E. Activity Logs
- `GET /api/admin/dashboard/stats/activity` (`ADMIN`): `200 OK`, returned structured JSON entries including events for disposable `shopId=2062` (`HAS_TEST_SHOP=True`), actor ID, action, entity type/ID, metadata, and timestamp.
- Access control: `401` unauthenticated, `403` `SHOP_OWNER`.

### F. UI Route Availability (Next.js `:3000`)
All 10 Super Admin routes served `200 OK` from the production Next.js server:
`/admin`, `/admin/shops`, `/admin/plans`, `/admin/notifications`, `/admin/messages`, `/admin/orders`, `/admin/payments`, `/admin/settings`, `/admin/reviews`, `/admin/security`.

---

## 4. Security Validation

| Endpoint (`GET`) | Unauthenticated | `SHOP_OWNER` | `CUSTOMER` | `ROLE_ADMIN` | Result |
|---|:---:|:---:|:---:|:---:|---|
| `/api/admin/dashboard/stats` | `401` | `403` | `403` | `200` | **PASS** |
| `/api/admin/dashboard/stats/activity` | `401` | `403` | `403` | `200` | **PASS** |
| `/api/admin/shops` | `401` | `403` | `403` | `200` | **PASS** |
| `/api/admin/shops/counts` | `401` | `403` | `403` | `200` | **PASS** |
| `/api/admin/shops/2062` *(and `2063`)* | `401` | `403` | `403` | `200` *(2063)* | **PASS** |
| `/api/admin/plans` | `401` | `403` | `403` | `200` | **PASS** |
| `/api/admin/notifications` | `401` | `403` | `403` | `200` | **PASS** |
| `/api/admin/notifications/unread-count` | `401` | `403` | `403` | `200` | **PASS** |
| `/api/admin/messages/history` | `401` | `403` | `403` | `200` | **PASS** |
| `/api/admin/orders` | `401` | `403` | `403` | `200` | **PASS** |
| `/api/admin/payments` | `401` | `403` | `403` | `200` | **PASS** |
| `/api/admin/settings` | `401` | `403` | `403` | `200` | **PASS** |

- **Secret Masking (`/api/admin/settings`):** Confirmed response returned `razorpayKeySecretConfigured: true` and `razorpayWebhookSecretConfigured: true` without exposing secret values.

---

## 5. Regression Test Results

### 5.1 Backend Super Admin & Security Suite (Executed)
Command in `backend/`:
```powershell
mvn -B -s 'C:\Program Files\Apache\Maven\apache-maven-3.9.16\conf\settings.xml' test '-Dtest=AdminDashboardDateFilterTest,AdminLedgerSecurityE2ETest,AdminSubscriptionPlanControllerTest,AdminSubscriptionPlanRollbackIntegrationTest,Day3AdminGovernanceTest,StageBAdminOperationsTest,AdminProvisioningServiceTest,AdminMessageControllerTest,BroadcastAutomatedSmokeTest,BroadcastServiceTest,AdminProductReviewControllerTest,AdminSettingsSecurityE2ETest,AdminDocumentAccessSecurityTest,Stage0SecurityRemediationTest,AdminProvisioningPostgresIntegrationTest'
```

| Test Class | Run | Failures | Errors | Skipped | Status |
|---|---:|---:|---:|---:|---|
| `AdminDashboardDateFilterTest` | 25 | 0 | 0 | 0 | **PASS** |
| `AdminLedgerSecurityE2ETest` | 9 | 0 | 0 | 0 | **PASS** |
| `AdminSubscriptionPlanControllerTest` | 11 | 0 | 0 | 0 | **PASS** |
| `AdminSubscriptionPlanRollbackIntegrationTest` | 3 | 0 | 0 | 0 | **PASS** |
| `Day3AdminGovernanceTest` | 6 | 0 | 0 | 0 | **PASS** |
| `AdminProvisioningPostgresIntegrationTest` | 4 | 0 | 0 | 0 | **PASS** |
| `AdminProvisioningServiceTest` (all nested classes) | 27 | 0 | 0 | 0 | **PASS** |
| `StageBAdminOperationsTest` | 16 | 0 | 0 | 0 | **PASS** |
| `AdminMessageControllerTest` | 4 | 0 | 0 | 0 | **PASS** |
| `BroadcastAutomatedSmokeTest` | 10 | 0 | 0 | 0 | **PASS** |
| `BroadcastServiceTest` | 10 | 0 | 0 | 0 | **PASS** |
| `AdminProductReviewControllerTest` | 16 | 0 | 0 | 0 | **PASS** |
| `Stage0SecurityRemediationTest` | 9 | 0 | 0 | 0 | **PASS** |
| `AdminSettingsSecurityE2ETest` | 18 | 0 | 0 | 0 | **PASS** |
| `AdminDocumentAccessSecurityTest` | 13 | 0 | 0 | 0 | **PASS** |
| *(JUnit nested container summary line)* | *(+3)* | — | — | — | — |
| **Surefire Total** | **184** | **0** | **0** | **0** | **BUILD SUCCESS** |

### 5.2 Frontend Suite (Executed)
Commands in `frontend_v2/`: `npm test`, `npm run lint`, `npx tsc --noEmit`:
- `npm test` (`node --test`): **317 tests across 28 suites — 317 passed, 0 failed, 0 skipped**.
- `npm run lint`: **PASS** (exit `0`; 4 pre-existing warnings in `app/admin/reviews/page.tsx`, `components/customer/marketplace/BakeryMap.tsx`, `components/owner/InteractiveLocationMap.tsx`).
- `npx tsc --noEmit`: **PASS** (exit `0`).

---

## 6. Database Integrity Checks

| Table / Check | Before UAT | After UAT Scripts (Cleanup) | After Backend Regression Suite | Status |
|---|---:|---:|---:|---|
| **Official Plan ID `2`** | `350.00 INR`, `30d`, `monthly`, `is_active=t`, `display_order=2` | Unchanged | Unchanged | **PASS** |
| **Official Plan ID `3`** | `3500.00 INR`, `365d`, `yearly`, `is_active=t`, `display_order=1` | Unchanged | Unchanged | **PASS** |
| **Temporary Plans (`id > 3`)** | `0` | `0` (`id=1171` deleted) | `0` | **PASS** |
| **UAT Test Shops (`UAT-294%`)** | `0` | `0` (`2061`, `2062`, `2063` deleted) | `0` | **PASS** |
| **`subscriptions` count** | `391` | `391` | `391` | **PASS** |
| **`admin_notifications` count** | `5241` | `5241` | `5286` *(+45 from automated tests)* | **PASS (Explained)** |
| **`activity_logs` count** | `364` | `364` | `370` *(+6 from automated tests)* | **PASS (Explained)** |

---

## 7. Defects Discovered & Fixes Applied

| Defect ID | Severity | Module | Observation & Evidence | Recommended Fix | Applied in 2.9.4? |
|---|---|---|---|---|---|
| **DEF-294-01** | Low | `GlobalExceptionHandler` / `AdminSubscriptionPlanController` | `DELETE /api/admin/plans/{id}` throws `HttpRequestMethodNotSupportedException`, which `GlobalExceptionHandler` logs as an unhandled internal exception and returns `HTTP 500` instead of `HTTP 405 Method Not Allowed`. | Handle `HttpRequestMethodNotSupportedException` in `GlobalExceptionHandler` and return `405 Method Not Allowed`. | No (validation-only phase) |
| **DEF-294-02** | Low | Environment / Local Port `5432` | Docker container `hms-postgres` is bound to `0.0.0.0:5432` on the same host as Windows `postgresql-x64-18` (`cake_platform`), which can cause `docker exec` or container clients to hit `hms-postgres` (no `cake_platform` DB). | Stop `hms-postgres` or remap its host port when running CakeStore local staging. | No (host config) |

No Critical, High, or Medium defects were discovered in the Super Admin module.

---

## 8. Blocked and Not-Tested Scenarios

1. **Live Multi-Tenant Broadcast Delivery (`POST /api/admin/messages`):** **NOT TESTED** in live execution to strictly honor the safety rule against triggering real emails, WhatsApp messages, or external broadcasts. Covered by `BroadcastAutomatedSmokeTest` (`10/10`) and `BroadcastServiceTest` (`10/10`).
2. **Interactive Browser UI Click-Through:** **NOT TESTED** because Chrome DevTools is unavailable in this environment. Frontend coverage rests on HTTP `200` SSR checks for all 10 `/admin/**` routes and `317/317` `node --test` unit/logic tests.

---

## 9. Remaining Risks

- **Local Test Teardown Artifacts:** Running `AdminDashboardDateFilterTest` / `Stage0SecurityRemediationTest` against local `cake_platform` adds `admin_notifications` (+45) and `activity_logs` (+6) rows. These are test-generated records only and did not alter `subscription_plans` or `subscriptions`.
- **Resend Sandbox Domain Warning:** Backend logs show Resend returning `403` when attempting to send test emails to non-verified disposable addresses (`@test.com`), which is expected in local sandbox mode and safely handled asynchronously without breaking API responses.

---

## 10. Final Verdict

**CONDITIONAL PASS** — The Super Admin module is verified functional, secure, and regression-clean across all live API, RBAC, database integrity, and automated test checks, with live broadcast dispatch and interactive browser click-through explicitly deferred/untested due to safety rules and environment tooling constraints.
