# CakeStore — Focused Existing Website & Custom Cake Feature Audit (Read-Only)

**Repository:** `D:\PROJECTS\CAKE SAAs1` (branch `development`)  
**Scope:** Strictly read-only inspection of Bakery Website Management (`/dashboard/owner/website`) and Custom Cake Management (`/dashboard/owner/custom-cakes`).

---

## MODULE A — Bakery Website Management

### Capability Matrix

| Capability | Implemented | Partial | Missing | Evidence |
| --- | --- | --- | --- | --- |
| Website settings | Yes | — | — | `frontend_v2/app/dashboard/owner/website/page.tsx`, `OwnerStorefrontController` (`GET/PUT /settings`, `PUT /website`), `ShopStorefrontSettings` |
| Logo management | Yes | — | — | `Shop` logo/profile image fields, `MediaController`, `/dashboard/owner/settings` & `/dashboard/owner/website` |
| Banner management | Yes | — | — | `OwnerStorefrontController` (`/banners` GET/POST/PUT/DELETE), `ShopBanner` entity, `heroBannerEnabled` |
| Branding/theme customisation | — | Yes | Full theme/font/color-palette builder | `ShopStorefrontSettings` controls section visibility, not custom CSS/font/color-scheme tokens |
| Homepage section management | Yes | — | — | `ShopStorefrontSettings`: `heroBannerEnabled`, `topRatedEnabled`, `reviewsEnabled`, `bakeryInfoEnabled`, `categoriesEnabled`, `filtersEnabled`, `ratingsEnabled`, `aboutStoryEnabled`, `aboutImageEnabled`, `fulfillmentEnabled` |
| Social links | Yes | — | — | `OwnerStorefrontController` (`/social-links` GET/POST/PUT/DELETE), `ShopSocialLink` entity |
| Website preview | Yes | — | — | `website/page.tsx` links/previews live `/shop/[id]` storefront |
| Bakery subdomains | — | — | Yes | `Shop.java` has no `subdomain`, `slug`, or `customDomain` field; storefronts use `/shop/[id]` |
| Custom domains | — | — | Yes | Not present in `Shop.java`, `next.config.mjs`, or `OwnerStorefrontController` |
| SEO settings | — | Yes | Per-shop owner-editable SEO meta/OG form | `app/shop/[id]/layout.tsx` generates dynamic metadata & Schema.org `Bakery` JSON-LD from shop fields (`seoMetadataAndStructuredData.test.mjs`) |
| Mobile storefront | Yes | — | — | `app/shop/[id]/page.tsx` verified responsive at `375x812` in R-04.2 & `phase2dUiImprovements.test.mjs` |

---

## MODULE B — Custom Cake Management

### Capability Matrix

| Capability | Implemented | Partial | Missing | Evidence |
| --- | --- | --- | --- | --- |
| Customer request form | Yes | — | — | `CustomerInteractionController` (`POST /custom-cakes`), `/shop/[id]` custom cake tab, `ShopCustomFormField` |
| Cake specifications | Yes | — | — | `CustomCakeRequest`: `occasion`, `cakeType`, `flavour`, `servings`, `designDescription`, `budget`, `requiredDate`, `deliveryPreference`, `fieldValues` |
| Reference image uploads | Yes | — | — | `CustomCakeRequest.referenceImageUrl`, `ccFieldReferenceEnabled`, `CustomerMediaController` / `MediaController` |
| Owner request management | Yes | — | — | `frontend_v2/app/dashboard/owner/custom-cakes/page.tsx`, `OwnerInteractionController` (`GET /custom-cakes`, `POST /custom-cakes/{id}/respond`) |
| Quotation creation | — | Yes | Dedicated `Quotation` entity / itemized quote breakdown | `ownerResponse` text + `ConvertToOrderModal` (`POST /custom-cakes/{id}/convert-to-order`) sets order amount |
| Customer quotation approval | — | — | Yes | No customer-facing quote accept/reject endpoint or UI workflow |
| Advance/balance tracking | — | — | Yes | No custom-cake advance/deposit vs. balance split on `CustomCakeRequest` (standard `OrderPaymentLedgerService` applies only after conversion to `Order`) |
| Production scheduling | — | Yes | Dedicated kitchen production calendar/capacity | `CustomCakeRequest.requiredDate` + `ShopStorefrontSettings.leadTimeDays` |
| Preparation status | — | Yes | Custom-cake-specific prep stages | `CustomCakeRequest.status` (`PENDING`, `REVIEWED`, `ACCEPTED`, `REJECTED`); prep stages (`CONFIRMED`, `PREPARING`, `READY`) only exist after `convert-to-order` |
| Delivery tracking | — | Yes | Pre-conversion tracking | Once converted via `convert-to-order` (`convertedOrderId`, `convertedOrderNumber`), standard `/orders/[orderNumber]` tracking applies |
| Notifications | — | Yes | Real SMS/email in E2E | `OwnerInteractionController` / `OrderService` notifications; external dispatch disabled in `application-e2e.yml` |
| Request history | Yes | — | — | `CustomCakeRequest.createdAt`, `updatedAt`, `ownerResponse`, `convertedOrderNumber`, `OwnerInteractionController` |

---

## MODULE C — Integration & Architecture

- **Reusable Frontend Components:** `ConvertToOrderModal`, `ProductDetailModal`, `CartContext`, `ConfirmDialog`, `ToastProvider`, `Badge`.
- **Reusable Backend Services & APIs:** `OwnerStorefrontController`, `OwnerInteractionController`, `CustomerInteractionController`, `ShopAccessValidator`, `OrderService`, `OrderPaymentLedgerService`, `MediaController`.
- **Database Tables & Relationships:** `shop_storefront_settings`, `shop_banners`, `shop_social_links`, `shop_business_hours`, `shop_delivery_config`, `shop_custom_form_fields`, `custom_cake_requests`, `custom_cake_request_field_values` (all scoped by `shop_id`).
- **Mismatches / Gaps:**
  - `custom-cakes/page.tsx` references `QUOTED` / `NEW` / `FULFILLED` in UI count filters, whereas `CustomCakeRequest.java` documents `PENDING`, `REVIEWED`, `ACCEPTED`, `REJECTED`.
  - `Shop.java` uses numeric `/shop/[id]` rather than slug/subdomain/custom-domain routing.
- **Security & Tenant Isolation:** `OwnerStorefrontController` and `OwnerInteractionController` scope queries by authenticated owner's `shopId` via `ShopAccessValidator`.
- **Missing Tests:** Dedicated Vitest component specs for `website/page.tsx` and `custom-cakes/page.tsx` (currently covered by `OwnerInteractionControllerTest`, `CustomCakeOrderLifecycleSyncTest`, and `phase2StorefrontManagement.test.mjs`).

---

## Required Final Report Summary

1. **Existing Website Capabilities:** Section visibility toggles, banners, business hours, delivery config, social links, custom cake form-field builder, lead-time messaging, and live `/shop/[id]` storefront.
2. **Existing Custom Cake Capabilities:** Configurable customer request form, reference image URL, owner review/response, and 1-click `ConvertToOrderModal` (`POST /custom-cakes/{id}/convert-to-order`).
3. **Fully Implemented:** Website section toggles, banners, social links, mobile storefront, customer custom-cake submission, owner custom-cake listing/response/order conversion.
4. **Partially Implemented:** Branding/theme customisation, per-shop SEO editing, custom-cake quotation/advance/production-scheduling (handled via `ownerResponse` + post-conversion `Order` lifecycle).
5. **Backend-Only:** None within these two modules (both have dedicated `/dashboard/owner/website` and `/dashboard/owner/custom-cakes` UIs).
6. **Frontend-Only:** `QUOTED` / `FULFILLED` filter/count labels in `custom-cakes/page.tsx` (backend `CustomCakeRequest` uses `PENDING`, `REVIEWED`, `ACCEPTED`, `REJECTED`).
7. **Missing Capabilities:** Bakery subdomains/custom domains, full theme/color/font builder, formal customer quotation approval, and custom-cake advance/balance payment split.
8. **Evidence:** `OwnerStorefrontController.java`, `ShopStorefrontSettings.java`, `ShopBanner.java`, `ShopSocialLink.java`, `OwnerInteractionController.java`, `CustomerInteractionController.java`, `CustomCakeRequest.java`, `website/page.tsx`, `custom-cakes/page.tsx`, `OwnerInteractionControllerTest.java`, `CustomCakeOrderLifecycleSyncTest.java`.
9. **Recommended Enhancements (Out of Scope / Not Implemented):** Add `slug`/subdomain routing, formal `CustomCakeQuote` approval flow, and Vitest specs for `website/page.tsx` and `custom-cakes/page.tsx`.
10. **Suggested Implementation Dependencies:** `Shop.slug` migration before subdomain routing; `OrderPaymentLedgerService` for any future custom-cake advance/balance split.
