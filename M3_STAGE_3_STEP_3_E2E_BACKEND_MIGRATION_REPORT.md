# M3 Stage 3 — Step 3: Isolated E2E Backend Startup & Flyway Migration Report

**Verdict:** **`SUCCESS`**  
**Active Profile:** `e2e`  
**Backend Port:** `8082`  
**Target Database:** `cake_platform_e2e` (`localhost:5434`)  
**Services Running:** `cake-platform-db` (`5434->5432`) and `e2e` backend (`8082`) only. Redis, frontend, and all unrelated containers remain stopped.

---

## 1. Startup Command & Configuration

```powershell
mvn -f backend/pom.xml spring-boot:run "-Dspring-boot.run.profiles=e2e" "-Dspring-boot.run.arguments=--server.port=8082"
```

- **Spring profile:** `e2e` ([application-e2e.yml](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/application-e2e.yml)) — default profile was **not** used.
- **No secrets or credentials printed** in logs or this report.
- **External integrations:** `razorpay.*`, `mail.resend.api-key`, and `twilio.*` are cleared by `application-e2e.yml`. Startup log confirmed:
  - `[SMS_PROVIDER] Twilio SMS credentials are not configured. Operating in mock fallback mode.`
- **No source, configuration, migration, or Git changes were made.**

---

## 2. Database Guard & Identity Evidence

- **Startup log:**
  - `2026-12-21 17:48:45.374 --- [main] c.c.api.config.E2eDatabaseGuard : [E2E_DB_GUARD] Verified isolated E2E database 'cake_platform_e2e'.`
  - `2026-12-21 17:49:15.421 --- [main] o.s.b.w.embedded.tomcat.TomcatWebServer : Tomcat started on port 8082 (http) with context path '/'`
  - `2026-12-21 17:49:16.604 --- [main] c.c.a.config.e2e.E2eAccountProvisioner : [E2E_PROVISIONER] Verified synthetic E2E accounts & catalog (adminId=1, ownerId=2, shopId=1, secondShopId=2, expiredShopId=3, pendingKycShopId=4, lifecycleShopId=5, deletedShopId=6).`
- **SQL Identity (`cake_platform_e2e`):**
  - `current_database()` = `cake_platform_e2e`
  - `current_user` = `postgres`
- **`GET http://localhost:8082/actuator/info`:**
  - `{"e2e":{"isolated":true,"profileActive":true,"database":"cake_platform_e2e"}}`

---

## 3. Flyway Migration Results (V66–V68)

- **Startup log:**
  - `Current version of schema "public": 65`
  - `Migrating schema "public" to version "66 - external sales import foundation"`
  - `Migrating schema "public" to version "67 - financial reconciliation separation"`
  - `Migrating schema "public" to version "68 - settlement allocation and fee attribution"`
  - `Successfully applied 3 migrations to schema "public", now at version v68 (execution time 00:00.525s)`
- **`flyway_schema_history` (read-only SQL):**
  - `66 | external sales import foundation | t | 2026-12-21 17:48:46.969842`
  - `67 | financial reconciliation separation | t | 2026-12-21 17:48:47.499757`
  - `68 | settlement allocation and fee attribution | t | 2026-12-21 17:48:47.575064`
  - **`failed_migrations`:** `0`

---

## 4. Schema Verification Results (Read-Only SQL)

- **New tables (`3/3` present):** `external_order_fulfillments`, `sales_import_batches`, `sales_import_rows`.
- **New columns (`23/23` checked present):**
  - `sales_entries` (`10`): `aggregator_collected`, `aggregator_gateway_fee_amount`, `aggregator_platform_fee_amount`, `bakery_direct_collected`, `card_acquirer_collected`, `card_acquirer_fee_amount`, `expected_aggregator_settlement`, `expected_card_acquirer_settlement`, `fee_attribution_status`, `imported_at`.
  - `sales_entry_collections` (`2`): `collection_source`, `settlement_provider`.
  - `sales_ledger_adjustments` (`8`): `external_refund_reference`, `is_goodwill_override`, `issued_by`, `refund_payment_method`, `refund_responsibility`, `refunded_at`, `settlement_category`, `settlement_provider`.
  - `sales_settlement_batches` (`1`): `settlement_category`.
  - `sales_settlement_allocations` (`2`): `idempotency_key`, `settlement_category`.
- **Constraints (`10/10` checked present):** `chk_sales_entries_source_channel`, `fk_sales_entries_import_batch_shop`, `uq_sales_entries_id_shop_id`, `chk_sec_collection_source`, `fk_sec_entry_shop`, `chk_sla_refund_required_metadata` (`convalidated = f`, intentionally `NOT VALID` per V66), `chk_sla_settlement_adj_metadata`, `chk_sla_settlement_category`, `chk_ssa_settlement_category`, `chk_ssb_settlement_category`.
- **Indexes (`6/6` checked present):** `idx_ext_fulfillment_shop_status`, `idx_sales_entries_import_batch`, `uq_sales_import_batches_shop_idem`, `idx_sales_import_rows_batch_status`, `uq_sales_adj_shop_ext_refund`, `uq_ssa_shop_idem`.

---

## 5. Before-and-After Record Counts

| Table | Before (Step 1) | After (Step 3) | Change |
| :--- | ---: | ---: | ---: |
| `users` | `254` | `254` | `0` |
| `shops` | `6` | `6` | `0` |
| `orders` | `145` | `145` | `0` |
| `sales_entries` | `0` | `0` | `0` |
| `sales_entry_collections` | `0` | `0` | `0` |
| `sales_settlement_batches` | `0` | `0` | `0` |
| `sales_settlement_allocations` | `0` | `0` | `0` |
| `sales_ledger_adjustments` | `0` | `0` | `0` |
| `sales_import_batches` | *(new)* | `0` | `0` |
| `sales_import_rows` | *(new)* | `0` | `0` |
| `external_order_fulfillments` | *(new)* | `0` | `0` |

---

## 6. Backend Health & Warnings

- **`GET http://localhost:8082/actuator/health`:**
  - `status`: **`UP`**
  - `db`: **`UP`** (`PostgreSQL`, `isValid()`)
  - `livenessState`: **`UP`**, `readinessState`: **`UP`**, `ping`: **`UP`**, `diskSpace`: **`UP`**
- **Non-blocking startup warnings observed:**
  - `spring.jpa.open-in-view is enabled by default` (pre-existing Spring Boot default warning).
  - `Appender named [JSON_STDOUT] not referenced` (pre-existing Logback config warning).
  - `[SMS_PROVIDER] Twilio SMS credentials are not configured. Operating in mock fallback mode.` (expected under `e2e` profile).
- **Database / migration errors:** **None.**

---

## 7. Final Verdict & Stop Condition

**`SUCCESS`**

Stopping here as instructed. No synthetic financial data was seeded, the frontend was not started, and Redis/other containers remain stopped. Awaiting separate approval for the next UAT step.
