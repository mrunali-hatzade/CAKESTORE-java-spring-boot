# CakeStore Development Progress

**Version:** Draft 1.0 \| **Last updated:** 10 December 2026

## Overall status

-   Roadmap: Draft; approval pending.
-   Implementation authorisation: Not granted.
-   Current milestone: M0 (Accepted); M1 (Unified Sales Ledger M1.1–M1.5) Complete with documented limitations (Playwright live walkthrough deferred).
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

## Remaining open findings for M1+

1.  Decide customer profile/address UI scope (deferred).
2.  Decide owner/admin chat UI scope (deferred).
3.  Define formal custom cake quotation, customer approval, advance/balance and production requirements (deferred to M8+).
4.  Define inventory deduction policy for CakeStore, manual and imported sales (M6).
5.  Run Playwright E2E round-trip for newly added owner product add-on authoring (when E2E services are started).

## Milestone tracking

  -----------------------------------------------------------------------
  Milestone         Status            Approval          Evidence
  ----------------- ----------------- ----------------- -----------------
  M0 --- Existing   Completed         Accepted          CAKESTORE_M0_CLOSURE_VERIFICATION.md
  feature           (Accepted)                          
  completion and                                        
  technical                                             
  preparation                                           

  M1 --- Unified    Planning          Not authorized    CAKESTORE_M1_UNIFIED_SALES_LEDGER_PLAN.md
  sales ledger      refinement in                       
                    progress                            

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
-   2026-12-10: M0 completed (`custom-cakes/page.tsx` status alignment, `ProductModal.tsx` add-on authoring, `OwnerProducts.spec.tsx` 14/14, `OwnerCustomCakesAndWebsite.spec.tsx` 2/2, `tsc --noEmit`, `next lint`, and M1 Unified Sales Ledger design). See `advancement/CAKESTORE_M0_COMPLETION_REPORT.md`.
-   2026-12-10: M0 formally accepted by user; M1 Unified Sales Ledger technical plan created (`advancement/CAKESTORE_M1_UNIFIED_SALES_LEDGER_PLAN.md`). M1 implementation not authorized.

## Update protocol

After each approved milestone, record date, scope completed/deferred,
files changed, migrations, APIs/data model, exact tests/results,
security/tenant checks, known defects/risks and user acceptance status.
Never mark accepted merely because implementation finished.
