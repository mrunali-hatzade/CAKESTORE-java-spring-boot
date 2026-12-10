# CakeStore Master Product & Development Specification

**Version:** Draft 1.0 \| **Date:** 10 December 2026\
**Repository:** `D:\PROJECTS\CAKE SAAs1` \| **Observed branch:**
`development`

> **DRAFT --- requires review and approval before implementation.** This
> document consolidates the two user-supplied audits and confirmed
> product decisions. It is not blanket permission to implement every
> phase.

## 1. Product vision

CakeStore is a multi-tenant SaaS platform for bakeries and home bakers.
Its direction is an all-in-one bakery operating and business-growth
platform: customer discovery and ordering, owner operations,
multi-channel sales, inventory, custom cake workflows, subscriptions,
premium AI insights and admin governance.

Retain the existing Spring Boot modular monolith unless measured scale
justifies a different architecture.

## 2. Product principles

1.  Extend existing features before rebuilding.
2.  Enforce shop-level tenant isolation on every shop-owned operation.
3.  Keep gross sales, discounts, refunds, platform fees, net sales,
    collections and settlements distinct.
4.  Audit financial, inventory, subscription and administrative changes.
5.  Make imports/retries idempotent.
6.  Enforce security, permissions and premium entitlements on the
    backend.
7.  Correct financial/inventory records through audited adjustments, not
    silent deletion.
8.  Deliver one approved milestone at a time.
9.  Start external channels with manual entry; investigate official API
    access before promising automation.
10. No public deployment until development and final QA are approved.

## 3. Existing technical baseline (audit-reported; reverify before implementation)

-   Backend: Java 17, Spring Boot 3.3.2, Spring Security, Spring Data
    JPA/Hibernate, PostgreSQL 16, Flyway, Redis/Bucket4j, Maven.
-   Frontend: Next.js 14.2.5 App Router, React 18, TypeScript, Tailwind.
-   Tests reported: 1,334 backend; 318 legacy Node; 91 Vitest; 37
    Playwright.
-   E2E: isolated `cake_platform_e2e`, backend 8082, frontend 3100.
-   CI: GitHub Actions backend, frontend and E2E validation.

## 4. Existing functionality to preserve

### Customer

Marketplace/discovery; bakery storefront and product browsing; variants
and customer-side add-ons; cart; COD/self-pickup checkout; OTP
authentication/order tracking; refund requests/tracking; product
reviews; custom cake requests. Customer address/profile backend exists,
but dedicated pages are reported missing/partial.

### Bakery owner

Login/route guard; onboarding/KYC; dashboard/analytics; product CRUD,
variants, stock controls and media; order lifecycle/cancellation; refund
review/offline dispatch; delivery slots, coupons, gallery, reviews,
inquiries and custom cake management; subscription page. Owner chat
backend exists; dedicated UI was reported missing.

### Admin

Dashboard/activity; shop lifecycle/KYC; plan management;
notifications/broadcasts; orders, payments, reviews, feedback,
enquiries, messages, settings and security.

### Platform

JWT/RBAC and customer OTP; tenant access validation; Redis/Bucket4j rate
limiting with fallback; payment/refund ledger and idempotency;
local/Azure Blob storage and caching; Flyway and E2E database guard.

## 5. Website module --- existing capabilities

Focused audit reports: - Owner route `/dashboard/owner/website`. -
Storefront settings via `OwnerStorefrontController`. - Banner CRUD and
`ShopBanner`. - Section visibility controls in
`ShopStorefrontSettings`. - Social-link CRUD and `ShopSocialLink`. -
Preview of live `/shop/[id]`. - Logo/profile image fields and media
management. - Business hours, delivery configuration, custom cake form
fields and lead-time messaging. - Dynamic metadata and Bakery Schema.org
JSON-LD. - Mobile storefront verified at 375x812 in R-04.2.

Partial/missing: - Full theme/font/colour-palette builder. - Per-shop
editable SEO/OG form. - Bakery subdomains and custom domains. - Current
storefront routing reported as numeric `/shop/[id]`.

**Decision:** enhance the existing website module; do not build a
duplicate website module. Treat subdomains/custom domains as later work
requiring slug/domain architecture, routing, verification and hosting
design.

## 6. Custom cake module --- existing capabilities

Focused audit reports: - Customer request form on `/shop/[id]`,
configurable fields via `ShopCustomFormField`. - Specifications:
occasion, cake type, flavour, servings, design description, budget,
required date, delivery preference and field values. - Reference image
URL support. - Owner management at `/dashboard/owner/custom-cakes`. -
Owner response and conversion via
`POST /custom-cakes/{id}/convert-to-order`. - Conversion creates a
standard order and stores converted order identifiers. - Existing order
tracking/payment ledger apply after conversion.

Partial/missing: - No formal quotation entity/itemised quote workflow. -
No customer quote accept/reject endpoint/UI. - No explicit custom-cake
advance/deposit and balance split before/at conversion. - Custom-cake
preparation stages and pre-conversion delivery tracking are
incomplete. - Production calendar/capacity not established. - UI labels
`QUOTED`, `NEW`, `FULFILLED` reportedly do not align with backend
`PENDING`, `REVIEWED`, `ACCEPTED`, `REJECTED`.

**Decision:** extend the existing request-to-order workflow. Do not
rebuild requests. First resolve status contract mismatch and inspect
current DTO/UI behaviour.

## 7. Confirmed product requirements

### Unified sales

Support CakeStore, walk-in, WhatsApp, phone, Zomato, Swiggy and other
external channels.

### Manual sales/POS

Provide both: - Quick entry: total amount, channel, payment method,
optional notes/customer. - Item-wise entry: existing/custom items,
quantity, selling price, discount and calculated totals.

Quick entries do not provide reliable item-level product insights unless
line items are captured. Manual/external sales must not accidentally
create ordinary CakeStore customer orders or trigger customer order
notifications.

### Sales dashboard

All channels. Primary headline metric is **net revenue**. Also show
gross sales, discounts, refunds, platform deductions where known, amount
collected and pending settlement separately. Include
today/yesterday/week/month/custom ranges, channel/product performance
where data supports it, and distinguish transaction count from actual
order count.

Define channel-specific net revenue semantics. Do not conflate platform
fees with customer discounts or order value with settlement received.

### Subscription cancellation

Owner cancellation takes effect at the end of the paid period. Access
continues until effective date; no future renewal after cancellation.
Cancellation is distinct from expiry and account deletion. Reactivation
rules must be defined.

### External sales

Manual entry first, then CSV/Excel import with preview, mapping,
validation, duplicate detection, row-level errors and import history.
Official APIs are later and conditional on partner
approval/documentation. Keep gross order value, discounts, commissions,
refunds, net settlement and settlement received separate. Initially
external sales are not CakeStore customer orders.

### Inventory

Both finished products and raw materials/ingredients. Potential
capabilities: stock levels, purchases, suppliers, units/conversions,
adjustments, wastage, low-stock alerts, stock history and valuation.
Recipe/BOM-based ingredient consumption can follow after core inventory
is reliable. Prevent double deduction across manual, imported and
CakeStore sales.

### Premium AI assistant

Premium subscription owners only; backend entitlement required. Include
automatic dashboard insights and conversational chat. Use
backend-calculated, shop-scoped metrics; show period/evidence;
distinguish facts from recommendations; do not guarantee growth; no
autonomous financial, pricing, discount or messaging actions; add usage
limits and cost monitoring.

## 8. Proposed enhancements --- pending approval

These were suggested, not explicitly approved as mandatory scope: -
Loyalty points, tiers and referrals. - Broader CRM and marketing. -
Advanced custom cake production scheduling/kitchen capacity. - Full
visual website theme builder. - Custom domains/subdomains. - Advanced
platform-wide BI and forecasting. Do not silently convert these into
committed scope.

## 9. Proposed milestone roadmap

### M0 --- Existing feature completion and technical preparation

Verify audit findings; resolve website/custom-cake status/API/UI
mismatches; verify add-on authoring gap; decide customer profile/address
and chat UI scope; clarify subscription lifecycle; inspect
order/payment/refund/analytics models before sales schema; define
acceptance criteria and tests.

### M1 --- Unified sales ledger

Design canonical sales records without duplicating existing
orders/payments. Define source/channel, external reference,
gross/discount/refund/fee/net/collection/settlement semantics, tenant
scope, audit and idempotency. Map CakeStore orders without double
counting.

### M2 --- Manual sales/POS

Quick and item-wise entry; channels and payment methods; optional
customer/notes; audited corrections/voids; no unintended customer
notifications.

### M3 --- Daily sales dashboard

Net revenue headline; separate financial breakdown; channel comparisons;
date filters/trends; product analytics only when item data exists;
exports.

### M4 --- Subscription cancellation

End-of-period cancellation, effective date/status, no future renewal,
reactivation rules, audit/history.

### M5 --- External sales imports

Manual external sales; CSV/Excel preview, mapping, validation, duplicate
detection, idempotency, import logs and reconciliation.

### M6 --- Inventory

Finished goods and raw materials; suppliers/purchases;
units/conversions; adjustments, wastage, low-stock alerts and audit
trail; later recipe/BOM and controlled deductions.

### M7 --- Premium AI assistant

Backend premium entitlement; shop-scoped metrics; automatic insights and
conversational chat; evidence, usage limits and cost controls; human
approval for actions.

### M8+ --- Optional expansion

Loyalty/retention; advanced custom cake quotation/production; website
theme/domain enhancements; CRM/marketing; advanced BI. Each requires
separate approval.

## 10. Global engineering and safety rules

-   Preserve the modular monolith.
-   Reuse existing services/entities; do not duplicate
    order/payment/refund systems.
-   Enforce authenticated shop scope on every shop-owned API.
-   Review migration compatibility and rollback strategy.
-   Do not modify official subscription plan IDs 2 or 3 without explicit
    approval.
-   No destructive database operations.
-   Playwright E2E must target `cake_platform_e2e`, never
    `cake_platform`.
-   Preserve `E2eDatabaseGuard` and fail-closed DB verification.
-   Keep synthetic E2E identities/data isolated.
-   No real SMS/email/WhatsApp/broadcast dispatch or external partner
    dispatch in E2E.
-   Do not enable live Razorpay checkout or actual money transfers
    without separate approval; refunds remain manual/offline unless
    separately authorised.
-   Do not modify unrelated Docker containers/volumes.
-   No commit, push, deploy or publish unless explicitly requested.
-   No production secrets/environment changes without approval.

## 11. Antigravity execution protocol

At the start of a task, read this file, `CAKESTORE_ROADMAP.md` and
`CAKESTORE_PROGRESS.md`. Inspect current repository/branch. Identify the
currently approved milestone. Do not implement future milestones or
pending optional ideas. Present a short plan and flag risky schema/API
decisions before editing. Implement only the approved milestone. Run
relevant backend/frontend/security/tenant/E2E tests. Report changed
files, migrations, API changes, test results, limitations and
deviations. Update progress with evidence. Stop for review/approval
before the next milestone.

If scope is ambiguous or touches financial data, tenant isolation,
external dispatch or production data, stop and ask rather than guessing.

## 12. Current status

Both audits received. Primary product decisions received. Roadmap and
spec are drafts pending approval. M0 implementation has not started.
This document does not grant implementation authorisation.
