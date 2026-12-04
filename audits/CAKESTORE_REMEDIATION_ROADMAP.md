# CakeStore SaaS — Remediation Roadmap & Execution Plan

**Author:** Senior SaaS Architect & Security Engineer  
**Date:** November 30, 2026  
**Document Purpose:** Prioritized, phased engineering roadmap to bring CakeStore SaaS from 78/100 to 100/100 Production Readiness.

---

## Roadmap Overview & Staging Model

| Stage | Focus Area | Complexity | Estimated Effort | Production Blocker? | Key Deliverables |
|:---|:---|:---:|:---:|:---:|:---|
| **Stage 1** | **Distributed Infrastructure & State** | Medium | 3 Days | **YES (for multi-replica)** | Redis-backed Bucket4j rate limiting, distributed session locking. |
| **Stage 2** | **Production Cloud Storage (S3 / Azure Blob)** | Medium | 2 Days | **YES (for stateless containers)** | Cloud storage adapter for bakery documents & product images. |
| **Stage 3** | **Webhook Dead-Letter Queue & Reliability** | Medium | 3 Days | **NO (Beta Blocker)** | Retry queue table with exponential backoff job for Razorpay webhooks. |
| **Stage 4** | **Frontend Performance & UX Polish** | Low | 1 Day | **NO** | Replace `<img>` with Next.js `<Image />`, resolve hook deps, custom error pages. |
| **Stage 5** | **DevOps, Observability & Local Test Harness** | Medium | 2 Days | **NO** | Micrometer Tracing, local Docker runner script for Testcontainers. |

---

## Detailed Execution Stages

### Stage 0: Critical Security & Privacy Hardening
- **Objective:** Eliminate any public customer PII exposure and harden production endpoints.
- **Tasks:**
  1. **Audit & Mask Order Details on Public Storefront:**
     - In `CustomerStorefrontController.java`, ensure `GET /api/storefront/orders/{orderNumber}` returns masked customer contact details (e.g. `+91 98****1234`, masked delivery address) if the request is not authenticated via the customer's verified JWT or OTP session.
     - Direct customers to verify via OTP `/api/guest/tracking/request-otp` to view full order fulfillment details.
  2. **Disable Swagger/OpenAPI in Production:**
     - Update OpenAPI configuration to activate Swagger UI strictly on `dev` and `test` Spring profiles.
- **Verification Gate:**
  - Automated security tests verifying unauthenticated callers cannot harvest customer phone numbers or delivery coordinates knowing only an `orderNumber`.

---

### Stage 1: Distributed Infrastructure & State
- **Objective:** Enable horizontal auto-scaling on Azure Container Apps without state divergence.
- **Tasks:**
  1. **Redis Integration for Rate Limiting:**
     - Add `bucket4j-redis` or Lettuce Redis client dependency.
     - Update `RateLimitingFilter.java` to back IP token buckets with Redis, ensuring shared rate limits across all container replicas.
  2. **Distributed Locking for Orders/Inventory:**
     - Replace in-memory or JVM-level synchronization with Redis distributed locks (Redisson or Spring Integration Redis) where DB pessimistic locking is not optimal.
- **Verification Gate:**
  - Simulate concurrent requests across two simulated instances sharing Redis; verify rate limits are strictly enforced globally.

---

### Stage 2: Production Cloud Storage Integration
- **Objective:** Migrate media and verification document storage from container disk to durable cloud object storage.
- **Tasks:**
  1. **Blob Storage Provider:**
     - Implement `CloudBlobStorageService` implementing `StorageService` using Azure Blob Storage SDK or AWS S3 SDK.
     - Retain local storage adapter for `dev` and `test` environments.
  2. **Secure Document Redirection:**
     - In `DocumentAccessController.java`, serve pre-signed cloud blob URLs or stream verified byte arrays directly with proper cache headers.
- **Verification Gate:**
  - File upload and signed URL download tests against cloud mock/S3-compatible container.

---

### Stage 3: Webhook Dead-Letter Queue & Auto-Reconciliation
- **Objective:** Prevent lost payment or refund updates during network or DB hiccups.
- **Tasks:**
  1. **Webhook Dead-Letter Queue (DLQ):**
     - Create table `webhook_dead_letter_events` storing failed payloads, failure reasons, and retry counts.
     - Scheduled task `WebhookRetryScheduler` attempting re-processing up to 5 times with exponential backoff.
  2. **Automated Gateway Reconciliation Cron:**
     - Periodically scan payment intents and refund requests stuck in `PENDING` or `PROCESSING` for > 30 minutes and reconcile with Razorpay API.
- **Verification Gate:**
  - Simulate transient gateway/database failures; verify events transition to DLQ and recover automatically.

---

### Stage 4: Frontend Performance & UX Polish
- **Objective:** Maximize mobile storefront Core Web Vitals (LCP/CLS) and eliminate React lifecycle warnings.
- **Tasks:**
  1. **Image Optimization:**
     - Convert all remaining raw `<img>` tags in `app/admin/reviews/page.tsx` and `BakeryMap.tsx` to Next.js `<Image />` with specified dimensions or responsive layout.
  2. **Hook Dependency Closure:**
     - Wrap memoized callbacks in `InteractiveLocationMap.tsx` and `BakeryMap.tsx` with `useCallback` to satisfy ESLint exhaustive-deps.
  3. **Error Boundaries:**
     - Add polished custom `error.tsx` and `not-found.tsx` components under bakery storefront routes.
- **Verification Gate:**
  - `npm run lint` finishes with `0 errors, 0 warnings`.

---

### Stage 5: DevOps, Observability & Test Harness
- **Objective:** Provide full observability and smooth local developer onboarding.
- **Tasks:**
  1. **Observability:**
     - Enable Spring Boot Actuator Prometheus metrics endpoint (`/actuator/prometheus`).
     - Configure structured JSON logging with correlation IDs (`traceId`, `spanId`) passed across frontend and backend headers.
  2. **Local Integration Test Environment:**
     - Add PowerShell script (`scripts/run-integration-tests.ps1`) checking Docker daemon status before running Testcontainers, or providing an automated fallback to the local PostgreSQL 18.4 instance.
- **Verification Gate:**
  - End-to-end integration tests execute cleanly in both local developer workstations and CI runners.

---

## Summary of Next Steps
Execution should begin strictly with **Stage 0** and **Stage 1** upon user confirmation. All stages follow test-driven verification before progression.
