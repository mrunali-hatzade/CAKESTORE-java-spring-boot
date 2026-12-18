# CakeStore — Financial Rules & Owner Decision Document

**Milestone:** M2 Stabilization  
**Version:** 1.0  
**Status:** APPROVED — OWNER DECISIONS  
**Date:** 17 December 2026  
**Purpose:** Establish consistent financial definitions across the Order Ledger, Unified Sales Ledger, Manual POS and Settlement calculations.

---

## 1. Four Separate Financial Concepts

CakeStore must distinguish four financial concepts:

| Concept | Definition |
|---|---|
| Gross sales | Value of products sold before discounts, with delivery and other sale components separately identifiable. |
| Net revenue | Product revenue after discounts and product refunds, excluding separately reported tax and delivery income. |
| Collected amount | Money actually received by the bakery or through its payment gateway. |
| Expected settlement | Money still expected from an external payment provider, after applicable deductions and attributable refunds. |

These values must never be treated as interchangeable.

## 2. Approved Financial Rules

### FR-01 — Latest Order Payable
**Approved decision:** The latest `Order.totalAmount` is the authoritative customer payable amount.
- Must reflect product/variant prices, add-ons/upcharges, discounts, delivery charges, approved owner price adjustments, and tax (where applicable).
- Original subtotal must remain distinguishable from the latest payable.
- When reconciling an order into the sales ledger, use the latest approved financial values while preserving the underlying breakdown.

### FR-02 — Delivery Charges
**Approved decision:** Delivery income must remain separate from product revenue.

### FR-03 — Tax Treatment
**Approved decision:** Tax must remain separately identifiable, supporting both tax-inclusive and tax-exclusive pricing, with `NULL` retained for unknown tax.

### FR-04 — Refunds
**Approved decision:** Refunds must reduce net revenue and the relevant outstanding settlement expectation (only when attributable to that settlement), without double-counting, and keeping customer refunds separate from collection correction reversals.

### FR-05 — COD and Self-Pickup
**Approved decision:** Cash COD, cash self-pickup, and manual UPI are direct bakery collections (not gateway receivables); external-provider card and online gateway payments are gateway collections.

### FR-06 — Gateway Settlement
**Approved decision:** Expected settlement represents money still expecting from an external payment provider, accounting for gateway collections, actual deductions, attributable refunds, and provider-supported adjustments.

### FR-07 — Platform and Gateway Fees
**Approved decision:** Only actual provider fee information may be represented as actual deductions. Platform fees remain zero while no commission is charged; estimated fees must never be displayed as actual deductions; subscription fees remain separate.

### FR-08 — Correction Reversals
**Approved decision:** A correction reversal must reverse the original collection separately from customer refunds, linked to the original collection where possible.

### FR-09 — Multiple and Partial Collections
**Approved decision:** Multiple/partial/subsequent collections and different collection methods against one sale must be supported without creating separate sales.

### FR-10 — Net Revenue Definition
**Approved decision:** `Net Product Revenue = Product Gross Sales - Product Discounts - Product Refunds` (delivery income and tax separate).

---

## 3. Approval Record

| Item | Status |
|---|---|
| FR-01 to FR-10 | Approved |
| Financial definitions | Approved |
| Reporting separation | Approved |
| Technical verification | In Progress |
| Stage C implementation | Not yet authorized |
| M3 dashboard work | Not authorized |
| Production deployment | Not authorized |
