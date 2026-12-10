# CakeStore Development Progress

**Version:** Draft 1.0 \| **Last updated:** 10 December 2026

## Overall status

-   Roadmap: Draft; approval pending.
-   Implementation authorisation: Not granted.
-   Current milestone: None.
-   Public launch/deployment: Deferred.

## Discovery completed

  -----------------------------------------------------------------------
  Item                    Status                  Notes
  ----------------------- ----------------------- -----------------------
  Existing feature audit  Received                User-supplied read-only
                                                  audit

  Website/custom cake     Received                User-supplied focused
  focused audit                                   audit

  Sales dashboard         Confirmed               All channels

  AI assistant            Confirmed               Automatic insights +
                                                  chat

  External integrations   Confirmed               Manual first

  Manual sales            Confirmed               Quick + item-wise

  Revenue display         Confirmed               Net revenue primary

  Inventory               Confirmed               Finished products + raw
                                                  materials

  Subscription            Confirmed               End of paid period
  cancellation                                    

  AI access               Confirmed               Premium owners only
  -----------------------------------------------------------------------

## Important prior QA context

-   R-04.1 reported backend full suite: 1,334 tests, 0
    failures/errors/skips.
-   R-04.2 manual walkthrough verified public
    marketplace/storefront/product add-on/cart and mobile storefront.
    Authenticated Owner/Admin/Refund manual journeys were blocked by
    unprovisioned E2E credentials. Customer checkout journey was not
    completed manually.
-   Automated Playwright reported 37/37 across full and targeted runs in
    prior report.
-   Do not claim blocked manual journeys were manually verified.

## Open findings for M0

1.  Verify owner add-on authoring gap.
2.  Decide customer profile/address UI scope.
3.  Decide owner/admin chat UI scope.
4.  Resolve custom cake UI/backend status mismatch
    (`QUOTED`/`NEW`/`FULFILLED` vs
    `PENDING`/`REVIEWED`/`ACCEPTED`/`REJECTED`).
5.  Verify website settings/theme/SEO capabilities.
6.  Define formal custom cake quotation, customer approval,
    advance/balance and production requirements.
7.  Clarify subscription renewal/cancellation and provider behaviour.
8.  Inspect order/payment/refund/analytics models before sales ledger
    design.
9.  Define inventory deduction policy for CakeStore, manual and imported
    sales.

## Milestone tracking

  -----------------------------------------------------------------------
  Milestone         Status            Approval          Evidence
  ----------------- ----------------- ----------------- -----------------
  M0 --- Existing   Not started       Pending           ---
  feature                                               
  completion and                                        
  technical                                             
  preparation                                           

  M1 --- Unified    Not started       Pending           ---
  sales ledger                                          

  M2 --- Manual POS Not started       Pending           ---

  M3 --- Daily      Not started       Pending           ---
  sales dashboard                                       

  M4 ---            Not started       Pending           ---
  Subscription                                          
  cancellation                                          

  M5 --- External   Not started       Pending           ---
  sales imports                                         

  M6 --- Inventory  Not started       Pending           ---

  M7 --- Premium AI Not started       Pending           ---
  assistant                                             

  M8+ --- Optional  Proposed          Separate approval ---
  modules                                               
  -----------------------------------------------------------------------

## Change log

-   2026-12-10: Initial documentation draft created from supplied audits
    and confirmed decisions.

## Update protocol

After each approved milestone, record date, scope completed/deferred,
files changed, migrations, APIs/data model, exact tests/results,
security/tenant checks, known defects/risks and user acceptance status.
Never mark accepted merely because implementation finished.
