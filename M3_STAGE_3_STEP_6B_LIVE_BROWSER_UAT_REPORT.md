# CakeStore — M3 Stage 3 Step 6B: Live Browser UAT Report

**Mode:** Read-Only Live Browser UAT (Playwright Chromium)  
**Target:** Isolated E2E (`http://localhost:3100` → `http://localhost:8082` → `cake_platform_e2e` on `5434`, Flyway **V68**)  
**Final Verdict:** **`APPROVED WITH DOCUMENTED UI LIMITATIONS`**

---

## 1. Environment Verification

- **Frontend:** `http://localhost:3100/login` → **`HTTP 200`**
- **Backend:** `GET http://localhost:8082/actuator/health` → **`UP`** (`db: UP`, `livenessState: UP`, `readinessState: UP`)
- **Isolation metadata:** `GET http://localhost:8082/actuator/info` → `{"e2e":{"database":"cake_platform_e2e","isolated":true,"profileActive":true}}`
- **Database:** `current_database() = cake_platform_e2e`, `current_user = postgres`
- **Active synthetic owners:** `id = 255` (`SHOP_OWNER`, `ACTIVE`, `is_deleted = f`), `id = 256` (`SHOP_OWNER`, `ACTIVE`, `is_deleted = f`)
- **Observed browser API origins:** **`["http://localhost:8082"]` exclusively** (zero `8080` or production requests)

---

## 2. Owner A (`UAT-M3-Shop-A`) — Expected vs. Displayed Results

| Metric (`Dec 10–13, 2026`) | Expected | Displayed / API | Status |
| :--- | ---: | ---: | :--- |
| Bakery-direct collected | `₹1,750.00` | `₹1,750.00` | ✅ Pass |
| Card-acquirer subset (nested) | `₹500.00` | `Includes Card-Acquirer (subset)` `₹500.00` | ✅ Pass |
| Aggregator collected | `₹1,800.00` | `₹1,800.00` | ✅ Pass |
| Unknown legacy collected | `₹600.00` | `₹600.00` | ✅ Pass |
| Total collected | `₹4,150.00` | `₹4,150.00` | ✅ Pass |
| Expected aggregator settlement | `₹1,480.00` | `₹1,480.00` | ✅ Pass |
| Expected card-acquirer settlement | `₹480.00` | `₹480.00` | ✅ Pass |
| Combined expected settlement | `₹1,960.00` | `₹1,960.00` | ✅ Pass |
| Actual aggregator settlement | `₹1,480.00` | `₹1,480.00` | ✅ Pass |
| Actual card-acquirer settlement | `₹480.00` | `₹480.00` | ✅ Pass |
| Combined actual settlement | `₹1,960.00` | `₹1,960.00` | ✅ Pass |
| Outstanding settlement (all) | `₹0.00` | `₹0.00` | ✅ Pass |
| Over-settled amount (all) | `₹0.00` | Not rendered (hidden at `0`) | ✅ Pass |
| Unresolved legacy fee entries | `1` | Warning banner: *"1 historical sales entry has unresolved fee attribution..."* | ✅ Pass |
| Owner-funded refund | `₹200.00` | `Refunds: ₹200.00` (does not reduce `expectedAggregatorSettlement`) | ✅ Pass |

### Daily Window Checks (Owner A)
- **`Dec 10`:** `active = 4`, `gross = ₹3,900.00`, `net = ₹3,700.00`, `expAgg = ₹1,480.00`, `expCard = ₹480.00`, `exp = ₹1,960.00`, `legCnt = 1`, `ref = ₹200.00`, `S6 (₹250)` **excluded**.
- **`Dec 11`:** `active = 1` (`S6` `WALK_IN` `₹250.00` IST midnight boundary **included**), `bd = ₹1,750.00`, `cardSub = ₹500.00`, `agg = ₹1,800.00`, `unk = ₹600.00`, `totCol = ₹4,150.00`, `legCnt = 0`.
- **`Dec 12` (payout-only):** `actAgg = ₹500.00`, `actCard = ₹480.00`, `act = ₹980.00`, `out* = ₹0.00`, **`ov* = ₹0.00` (no false amber Over-settled alert)**.
- **`Dec 13` (payout-only):** `actAgg = ₹980.00`, `actCard = ₹0.00`, `act = ₹980.00`, `out* = ₹0.00`, **`ov* = ₹0.00` (no false amber Over-settled alert)**.

---

## 3. Owner B (`UAT-M3-Shop-B`) — Expected vs. Displayed Results & Tenant Isolation

Logged out of Owner A completely (cleared `localStorage`, `sessionStorage`, and cookies) before logging in as Owner B.

| Metric (`Dec 10–13, 2026`) | Expected | Displayed / API | Status |
| :--- | ---: | ---: | :--- |
| Aggregator collected | `₹500.00` | `₹500.00` | ✅ Pass |
| Unknown legacy collected | `₹9,999.00` | `₹9,999.00` | ✅ Pass |
| Total collected | `₹10,499.00` | `₹10,499.00` | ✅ Pass |
| Expected aggregator settlement | `₹450.00` | `₹450.00` | ✅ Pass |
| Actual aggregator settlement | `₹450.00` | `₹450.00` | ✅ Pass |
| Outstanding / Over-settled | `₹0.00` | `₹0.00` / hidden | ✅ Pass |
| Unresolved legacy fee entries | `1` | Warning banner visible | ✅ Pass |
| Shop A data leakage | None | `leaksShopA = false` | ✅ Pass |

---

## 4. Screenshots Captured & Visually Inspected

Stored in conversation scratch directory (no credentials or JWTs visible):
- `ownerA_full_Dec10_13.png` — Owner A full-period dashboard (`₹4,150.00` collected, nested card subset, both amber banners, `₹1,960.00` combined & `₹1,480.00`/`₹480.00` category settlements).
- `ownerA_legacy_warning.png` — Owner A `UNKNOWN_LEGACY` warning banner.
- `ownerA_Dec11_timezone.png` — Owner A `Dec 11` view showing `WALK_IN (1) ₹250.00` (`S6`) and `₹4,150.00` collections.
- `ownerA_mobile_390.png` — Owner A mobile `390×844` layout (`mobileOverflow = false`).
- `ownerB_full_Dec10_13.png` — Owner B full-period dashboard (`₹10,499.00` collected, `₹450.00` settlement, zero Shop A values).
- `ownerB_legacy_warning.png` — Owner B `UNKNOWN_LEGACY` warning banner.

---

## 5. Console, Network & Known UI Limitations

- **Failed network requests (`>= 400`):** **`0`** (`[]`).
- **Console errors (`2` benign browser policy messages):** `"Permissions policy violation: unload is not allowed in this document."` (no JS runtime exceptions).
- **Minor pre-existing UI limitation (outside `UnifiedDailySalesSection`):** At `390×844` mobile viewport width, the Owner Dashboard shell's top header bell/search control slightly overlaps the `Ctrl K` badge. The `UnifiedDailySalesSection` itself stacks cleanly with zero horizontal overflow (`mobileOverflow = false`).
- **Note on automated text check:** The explanatory caption in `Settlement Overview` contains the literal word `Over-settled` (*"Outstanding / Over-settled = current status of sales made in this period."*), so visual inspection of the screenshots confirmed **no** amber `Over-settled` alert row is actually rendered on any window.

---

## 6. Post-UAT Cleanup & Safety Confirmation

- Logged out of both Owner A and Owner B sessions cleanly.
- Deleted temporary credential file (`SESSION_PW_DELETED=True`) and temporary UAT script.
- Zero synthetic database records were deleted or modified.
- Zero services were stopped or restarted; no source, migration, or Git operations were performed.

---

## 7. Final Verdict

**`APPROVED WITH DOCUMENTED UI LIMITATIONS`**

M3 Stage 3 live browser UAT passed across all financial metrics, subset nesting, `UNKNOWN_LEGACY` warnings, timezone boundaries, payout-only days (no false over-settlement alerts), and cross-tenant isolation. Only the minor pre-existing `390px` shell-header overlap and benign `unload` permissions-policy warning were noted. Stopping here and awaiting review.
