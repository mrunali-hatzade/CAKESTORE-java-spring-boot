# CakeStore M4.5 — Playwright Locator Fix Report

**Status:** Completed  
**Milestone:** M4.5 — Final Verification & Closure  
**Scope:** E2E test locator fix only (`frontend_v2/e2e/specs/owner-products.spec.ts`)

---

## 1. Root Cause

In `frontend_v2/components/owner/ProductModal.tsx`, the product form contains two separate price inputs whose placeholder text contains `'Price (₹)'`:

- Line 975: `placeholder="Price (₹)"` (variant price)
- Line 1062: `placeholder="Add-on Price (₹)"` (add-on price)

In `frontend_v2/e2e/specs/owner-products.spec.ts` (line 33), `page.getByPlaceholder('Price (₹)')` used Playwright's default `exact: false` substring matching, which matched both inputs and triggered a Playwright strict-mode violation.

---

## 2. File Changed & Exact Fix

- **File modified:** `frontend_v2/e2e/specs/owner-products.spec.ts` (line 33)
- **Change:**

```ts
// Before
await page.getByPlaceholder('Price (₹)').fill('1250');

// After
await page.getByPlaceholder('Price (₹)', { exact: true }).fill('1250');
```

No `.first()` or `.nth()` selectors were used, and no production frontend components, backend code, API contracts, database schemas/migrations, Docker configuration, or unrelated E2E tests were modified.

---

## 3. Verification Results

All tests were run against the isolated E2E environment (`E2E_SKIP_WEBSERVER=1`, `NEXT_PUBLIC_API_URL=http://localhost:8082`, frontend standalone server on port `3100`, backend on port `8082`).

1. **Targeted single test:**
   - Command: `npx playwright test e2e/specs/owner-products.spec.ts --grep "validates, creates with variants, edits, persists across reload, and deletes a synthetic product"`
   - Result: **1 passed (11.2s)**, exit code `0`.

2. **Full Playwright E2E suite:**
   - Command: `npm run test:e2e`
   - Result: **37 passed (3.1m)**, **0 failed**, **0 skipped**, exit code `0`.

---

## 4. Remaining Failures

None.
