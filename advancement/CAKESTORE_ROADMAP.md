# CakeStore Roadmap

**Version:** Draft 1.0 --- approval pending \| **Date:** 10 December
2026

## Rules

-   One approved milestone at a time.
-   Inspect/reuse existing functionality before building.
-   Completion requires evidence and tests, not merely generated code.
-   Optional suggestions are not committed scope until approved.
-   No public deployment until development and final QA are approved.

  ---------------------------------------------------------------------------
  Milestone         Scope              Dependencies         Status
  ----------------- ------------------ -------------------- -----------------
  M0                Existing feature   Existing             Not started
                    completion and     application/audits   
                    technical                               
                    preparation                             

  M1                Unified sales      M0 data-model        Not started
                    ledger             assessment           

  M2                Quick and          M1                   Not started
                    item-wise POS                           

  M3                Daily sales        M1, M2               Not started
                    dashboard                               

  M4                End-of-period      Existing             Not started
                    subscription       subscription         
                    cancellation       module/M0            

  M5                External sales     M1, M2               Not started
                    entry and                               
                    CSV/Excel imports                       

  M6                Finished-product   Product catalogue;   Not started
                    and raw-material   M1/M2 policy         
                    inventory                               

  M7                Premium AI         M1, M3; M6 for       Not started
                    insights and chat  inventory insights   

  M8+               Loyalty, CRM,      Separate scope       Proposed
                    advanced custom    approval             
                    cake,                                   
                    website/domain and                      
                    BI                                      
  ---------------------------------------------------------------------------

## M0 --- Existing feature completion and technical preparation

-   Verify audit findings against current code.
-   Resolve custom cake UI/backend status mismatch.
-   Verify website and custom cake workflows.
-   Verify owner add-on authoring gap.
-   Decide customer profile/address and owner/admin chat UI scope.
-   Clarify subscription renewal/cancellation behaviour.
-   Inspect existing orders, payments, refunds and analytics before
    sales ledger design.
-   Define tenant scope, idempotency, audit and acceptance criteria.

**Exit criteria:** evidence-backed findings; no duplicate order/payment
architecture; tasks classified as fix/enhance/defer/not required; tests
and acceptance criteria agreed; user approves M0 scope.

## M1 --- Unified sales ledger

Define channel/source, external references,
gross/discount/refund/fees/net/collected/settlement semantics, tenant
scope, audit trail, idempotency and mapping to existing CakeStore orders
without duplicate counting.

**Exit criteria:** financial definitions documented; duplicate/retry and
tenant-isolation tests pass; existing orders reconcile correctly.

## M2 --- Manual POS

Quick entry and item-wise entry; walk-in, WhatsApp, phone, Zomato,
Swiggy and other channels; payment method; optional customer/notes;
audited corrections; no unintended customer orders or notifications.

**Exit criteria:** both entry methods work;
totals/validation/permissions/isolation/corrections tested.

## M3 --- Daily sales dashboard

Net revenue headline; gross, discounts, refunds, fees, collections and
settlements shown separately; date filters; channel comparisons;
item-level product insights only where supported.

**Exit criteria:** metric definitions reconcile to ledger; date
boundaries, tenant isolation and empty states tested.

## M4 --- Subscription cancellation

End-of-paid-period cancellation; access until effective date; no next
renewal; reactivation rules; distinct from expiry/account deletion.

**Exit criteria:** billing edge cases, owner UI and audit history
tested; official plan identities protected.

## M5 --- External sales imports

Manual external channel records; CSV/Excel preview, mapping, validation,
duplicate detection, idempotency, import history and row-level errors;
reconciliation fields kept distinct.

**Exit criteria:** safe re-import, invalid-row handling and
reconciliation tests pass. Do not assume partner API access.

## M6 --- Inventory

Finished goods and raw materials; suppliers/purchases;
units/conversions; adjustments, wastage, low-stock alerts and movement
history. Recipe/BOM may be a later sub-phase.

**Exit criteria:** auditable stock movements; correct conversions; no
double deductions; source-specific deduction rules documented; tenant
tests pass.

## M7 --- Premium AI assistant

Backend premium entitlement; automatic insights and chat; shop-scoped
verified metrics; evidence/date range; usage/cost controls; no
autonomous business or financial actions.

**Exit criteria:** premium/non-premium and cross-tenant tests pass;
unsupported claims guarded; failure and usage states handled.

## Proposed, not approved

Loyalty, CRM/marketing, advanced custom cake quotation/production, full
website theme builder, subdomains/custom domains and advanced BI require
separate approval.
