# CakeStore — Prioritized Remaining Work Roadmap

**Date:** December 1, 2026 | **Branch:** `development`  
*(Note: Stage 0 Security/PII and Stage 1 Redis Distributed Rate Limiting are already COMPLETE & VERIFIED and are not repeated below.)*

---

## Launch Blockers Classification

### MUST FIX BEFORE LAUNCH
1. **R-01 — Full CI/CD Test & Build Gate (`.github/workflows/ci.yml`):** Run full `mvn test` (with Postgres 16 + Redis 7 services) and `frontend_v2` `npm run lint && npm run build` on every PR/push before ACR image push.
2. **R-06 — Live Azure Blob Storage Verification:** Verify `AzureBlobStorageServiceImpl` (`azure_blob` provider, Managed Identity, User Delegation SAS URLs) in staging before production deployment; remove dead `CloudinaryUploadServiceImpl`.
3. **R-02 — Refund UI Wiring (if refunds are enabled at launch):** Connect `OrderDetailsModal.tsx` to `/api/owner/refunds` and `orders/[orderNumber]/page.tsx` to `/api/storefront/orders/{orderNumber}/refund-status|refund-request`.

### SHOULD FIX BEFORE LAUNCH
4. **R-03 — Frontend Automated Smoke Tests:** Add Playwright/Vitest tests covering storefront checkout, OTP tracking, owner dashboard, and admin flows.
5. **R-05 — Webhook Dead-Letter Queue (DLQ):** Persist failed Razorpay webhook events in `webhook_dead_letter_events` with scheduled exponential-backoff retry.
6. **R-07 — Backup Restoration Drill:** Document and execute a non-production PostgreSQL/Supabase point-in-time restore drill.

### CAN BE COMPLETED AFTER LAUNCH
7. **R-09 — Frontend Performance & Lint Polish:** Replace remaining `<img>` tags with Next.js `<Image />`, fix `useEffect` dependency warnings, and add custom route `error.tsx`/`not-found.tsx` boundaries.
8. **R-10 — Distributed Tracing & Alerting:** Add OpenTelemetry/Micrometer tracing and Azure Monitor alerts for 5xx spikes, Redis outages, and webhook failures.
9. **R-08 — `SUSPENDED` Shop Policy on `OwnerRefundController`:** Restrict `SUSPENDED` owners to read-only refund viewing or admin-mediated processing.

### FUTURE ROADMAP
10. **R-04 — Marketplace Split Online Payments (Razorpay Route):** Enable online customer order payments with automated bakery sub-merchant split settlements.

---

## Phased Execution Plan

- **Phase A — Critical Security & Financial Risks:** *(Stage 0 & Stage 1 DONE)* -> Remaining: `R-08` policy review.
- **Phase B — Broken / Disconnected Core Workflows:** Wire owner & customer refund UI (`R-02`).
- **Phase C — Missing SaaS Lifecycle Features:** Marketplace split-payouts (`R-04`) when expanding beyond COD/Pickup.
- **Phase D — Infrastructure & Reliability:** Full CI/CD gates (`R-01`), Azure Blob staging verification & Cloudinary cleanup (`R-06`), Webhook DLQ (`R-05`), DB restore drill (`R-07`).
- **Phase E — UX & Product Improvements:** Frontend automated tests (`R-03`), `<Image />` & React hook fixes (`R-09`).
- **Phase F — Future Enhancements:** OpenTelemetry distributed tracing & alerting (`R-10`).
