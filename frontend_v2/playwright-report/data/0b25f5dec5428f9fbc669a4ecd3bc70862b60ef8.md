# Instructions

- Following Playwright test failed.
- Explain why, be concise, respect Playwright best practices.
- Provide a snippet of code with the fix, if possible.

# Test info

- Name: owner-products.spec.ts >> R-03.4.4 Owner Product Management (CRUD, Variants & Stock) >> validates, creates with variants, edits, persists across reload, and deletes a synthetic product
- Location: e2e\specs\owner-products.spec.ts:6:3

# Error details

```
Error: locator.fill: Error: strict mode violation: getByPlaceholder('Price (₹)') resolved to 2 elements:
    1) <input value="" type="number" placeholder="Price (₹)" class="px-2.5 py-1.5 text-xs rounded-xl border border-owner-border bg-white text-owner-heading focus:outline-none focus:ring-1 focus:ring-brand-plum"/> aka getByRole('spinbutton', { name: 'Price (₹)', exact: true })
    2) <input value="" type="number" placeholder="Add-on Price (₹)" class="px-2.5 py-1.5 text-xs rounded-xl border border-owner-border bg-white text-owner-heading focus:outline-none focus:ring-1 focus:ring-brand-plum"/> aka getByRole('spinbutton', { name: 'Add-on Price (₹)' })

Call log:
  - waiting for getByPlaceholder('Price (₹)')

```

# Page snapshot

```yaml
- generic [ref=f1e1]:
  - generic [ref=f1e2]:
    - complementary [ref=f1e3]:
      - link "E2E Artisan Bakery Verified" [ref=f1e5] [cursor=pointer]:
        - /url: /dashboard/owner
        - generic [ref=f1e12]:
          - generic "E2E Artisan Bakery" [ref=f1e13]
          - generic [ref=f1e14]: Verified
      - navigation [ref=f1e19]:
        - link "Overview" [ref=f1e20] [cursor=pointer]:
          - /url: /dashboard/owner
        - link "Products" [ref=f1e28] [cursor=pointer]:
          - /url: /dashboard/owner/products
        - link "Cake Gallery" [ref=f1e34] [cursor=pointer]:
          - /url: /dashboard/owner/gallery
        - link "Orders" [ref=f1e42] [cursor=pointer]:
          - /url: /dashboard/owner/orders
        - link "Refunds" [ref=f1e48] [cursor=pointer]:
          - /url: /dashboard/owner/refunds
        - link "Custom Cakes" [ref=f1e54] [cursor=pointer]:
          - /url: /dashboard/owner/custom-cakes
        - link "Delivery Slots" [ref=f1e59] [cursor=pointer]:
          - /url: /dashboard/owner/delivery-slots
        - link "Storefront Website" [ref=f1e64] [cursor=pointer]:
          - /url: /dashboard/owner/website
        - link "Analytics" [ref=f1e70] [cursor=pointer]:
          - /url: /dashboard/owner/analytics
        - link "Sales Ledger" [ref=f1e75] [cursor=pointer]:
          - /url: /dashboard/owner/sales-ledger
        - link "Manual POS" [ref=f1e80] [cursor=pointer]:
          - /url: /dashboard/owner/pos
        - link "Coupons" [ref=f1e85] [cursor=pointer]:
          - /url: /dashboard/owner/coupons
        - link "Customers" [ref=f1e91] [cursor=pointer]:
          - /url: /dashboard/owner/customers
        - link "Store Inquiries" [ref=f1e99] [cursor=pointer]:
          - /url: /dashboard/owner/inquiries
        - link "Reviews" [ref=f1e106] [cursor=pointer]:
          - /url: /dashboard/owner/reviews
        - link "Store Settings" [ref=f1e111] [cursor=pointer]:
          - /url: /dashboard/owner/settings
        - link "Subscription" [ref=f1e117] [cursor=pointer]:
          - /url: /dashboard/owner/subscription
      - generic [ref=f1e122]:
        - button "Give Feedback" [ref=f1e123] [cursor=pointer]
        - generic [ref=f1e127]:
          - paragraph [ref=f1e128]: E2E Bakery Owner
          - paragraph [ref=f1e129]: e2e-owner@e2e.cakestore.test
          - paragraph [ref=f1e130]: "Shop ID: 1"
        - button "Sign Out" [ref=f1e131] [cursor=pointer]
    - generic [ref=f1e135]:
      - banner [ref=f1e136]:
        - generic [ref=f1e137]:
          - button "Go back to previous page" [ref=f1e138] [cursor=pointer]
          - link "ACTIVE 30 days left in subscription" [ref=f1e141] [cursor=pointer]:
            - /url: /dashboard/owner/subscription
            - generic [ref=f1e142]: ACTIVE
            - generic [ref=f1e143]: 30 days left in subscription
        - button "Open global search" [ref=f1e145] [cursor=pointer]:
          - generic [ref=f1e146]: Search orders, cakes, customers...
          - generic [ref=f1e151]:
            - generic [ref=f1e152]: ⌘
            - text: K
        - generic [ref=f1e153]:
          - button "Notifications" [ref=f1e155] [cursor=pointer]
          - button "Refresh dashboard data" [ref=f1e159] [cursor=pointer]:
            - generic [ref=f1e165]: Refresh
          - generic [ref=f1e166]:
            - generic [ref=f1e167]: "Bakery:"
            - button "Open" [ref=f1e168] [cursor=pointer]
          - button "Share Shop" [ref=f1e171] [cursor=pointer]
          - link [ref=f1e175] [cursor=pointer]:
            - /url: /shop/1
            - button "View Store" [ref=f1e176]
      - main [ref=f1e187]:
        - generic [ref=f1e190]:
          - generic [ref=f1e191]:
            - generic [ref=f1e192]:
              - heading "Product Catalog" [level=1] [ref=f1e193]
              - paragraph [ref=f1e194]: Manage your artisanal celebration cakes, size variants, custom categories, and live availability
            - generic [ref=f1e195]:
              - button "Generate Example" [ref=f1e196] [cursor=pointer]
              - button "Categories (0)" [ref=f1e199] [cursor=pointer]
              - button "Add Cake" [ref=f1e204] [cursor=pointer]
          - generic [ref=f1e206]:
            - textbox "Search cakes by name, description, category..." [ref=f1e211]
            - generic [ref=f1e212]:
              - button "All" [ref=f1e213] [cursor=pointer]
              - button "Uncategorized" [ref=f1e214] [cursor=pointer]
          - table [ref=f1e217]:
            - rowgroup [ref=f1e218]:
              - row [ref=f1e219]:
                - columnheader "Cake & Gallery" [ref=f1e220]
                - columnheader "Category" [ref=f1e221]
                - columnheader "Dietary" [ref=f1e222]
                - columnheader "Pricing" [ref=f1e223]
                - columnheader "Availability" [ref=f1e224]
                - columnheader "Actions" [ref=f1e225]
            - rowgroup [ref=f1e226]:
              - row [ref=f1e227]:
                - cell [ref=f1e228]:
                  - generic [ref=f1e229]:
                    - img "E2E Belgian Truffle Cake" [ref=f1e231]
                    - generic [ref=f1e232]:
                      - paragraph [ref=f1e233]: E2E Belgian Truffle Cake
                      - paragraph [ref=f1e234]: Rich dark chocolate ganache sponge for E2E testing
                - cell "Uncategorized" [ref=f1e235]
                - cell "🌱 Eggless" [ref=f1e237]
                - cell "₹550 – ₹950 2 Sizes" [ref=f1e240]:
                  - generic [ref=f1e242]:
                    - generic [ref=f1e243]: ₹550 – ₹950
                    - generic [ref=f1e244]: 2 Sizes
                - cell [ref=f1e245]:
                  - button "In Stock" [ref=f1e246] [cursor=pointer]
                - cell [ref=f1e248]:
                  - generic [ref=f1e249]:
                    - button "Edit Cake" [ref=f1e250] [cursor=pointer]
                    - button "Duplicate Cake" [ref=f1e253] [cursor=pointer]
                    - button "Delete Cake" [ref=f1e257] [cursor=pointer]
              - row [ref=f1e261]:
                - cell [ref=f1e262]:
                  - generic [ref=f1e263]:
                    - img "E2E Sold Out Red Velvet" [ref=f1e265]
                    - generic [ref=f1e270]:
                      - paragraph [ref=f1e271]: E2E Sold Out Red Velvet
                      - paragraph [ref=f1e272]: Currently sold out synthetic cake for availability checks
                - cell "Uncategorized" [ref=f1e273]
                - cell "Contains Egg" [ref=f1e275]
                - cell "₹700" [ref=f1e278]
                - cell [ref=f1e282]:
                  - button "Sold Out" [ref=f1e283] [cursor=pointer]
                - cell [ref=f1e285]:
                  - generic [ref=f1e286]:
                    - button "Edit Cake" [ref=f1e287] [cursor=pointer]
                    - button "Duplicate Cake" [ref=f1e290] [cursor=pointer]
                    - button "Delete Cake" [ref=f1e294] [cursor=pointer]
          - generic [ref=f1e300]:
            - generic [ref=f1e301]:
              - heading "Add New Cake to Storefront" [level=3] [ref=f1e303]
              - button [ref=f1e304] [cursor=pointer]
            - generic [ref=f1e309]:
              - generic [ref=f1e310]:
                - generic [ref=f1e311]:
                  - generic [ref=f1e312]:
                    - generic [ref=f1e313]: Cake Name **
                    - textbox "Cake Name **" [ref=f1e314]:
                      - /placeholder: e.g. Belgian Dark Truffle
                      - text: E2E Praline Cake 09205
                  - generic [ref=f1e315]:
                    - generic [ref=f1e316]: Description / Flavor Notes
                    - textbox "Description / Flavor Notes" [ref=f1e317]:
                      - /placeholder: Layered rich dark chocolate sponge with 54% Belgian ganache
                  - generic [ref=f1e318]:
                    - generic [ref=f1e319]:
                      - generic [ref=f1e320]: Category
                      - button "New Category" [ref=f1e321] [cursor=pointer]
                    - combobox [ref=f1e323]:
                      - option "Uncategorized" [selected]
                  - generic [ref=f1e324]:
                    - generic [ref=f1e325]:
                      - generic [ref=f1e326]: Pricing & Discount
                      - generic [ref=f1e332]: Synced with 500g
                    - generic [ref=f1e335]:
                      - generic [ref=f1e336]:
                        - generic [ref=f1e337]: Selling Price (₹) **
                        - spinbutton "Selling Price (₹) **" [ref=f1e338]: "450"
                        - paragraph [ref=f1e339]: Auto-synced with 500g
                      - generic [ref=f1e340]:
                        - generic [ref=f1e341]: Original Price / Compare-At (₹)
                        - spinbutton "Original Price / Compare-At (₹)" [ref=f1e342]
                        - paragraph [ref=f1e343]: Shows strikethrough badge (e.g. 15% OFF).
                  - generic [ref=f1e344]:
                    - generic [ref=f1e345]:
                      - generic [ref=f1e346]: Egg & Dietary Preference
                      - generic [ref=f1e350] [cursor=pointer]:
                        - checkbox "Allow Customer to Choose" [ref=f1e351]
                        - generic [ref=f1e352]: Allow Customer to Choose
                    - generic [ref=f1e353] [cursor=pointer]:
                      - checkbox "🌱 100% Pure Eggless Cake (Fixed)" [checked] [ref=f1e354]
                      - generic [ref=f1e355]: 🌱 100% Pure Eggless Cake (Fixed)
                    - generic [ref=f1e356]:
                      - generic [ref=f1e357] [cursor=pointer]:
                        - checkbox "🌱 Vegan Cake (Plant-Based)" [ref=f1e358]
                        - generic [ref=f1e359]: 🌱 Vegan Cake (Plant-Based)
                      - generic [ref=f1e360] [cursor=pointer]:
                        - checkbox "🌾 Gluten-Free Cake" [ref=f1e361]
                        - generic [ref=f1e362]: 🌾 Gluten-Free Cake
                  - generic [ref=f1e363]:
                    - generic [ref=f1e364]:
                      - generic [ref=f1e365]: Ingredients (Optional)
                      - generic [ref=f1e366]: 0/1000
                    - textbox "Enter the ingredients used in this cake (e.g. Dutch cocoa powder, Belgian couverture chocolate)..." [ref=f1e367]
                  - generic [ref=f1e368]:
                    - generic [ref=f1e369]:
                      - generic [ref=f1e370]: Allergen Information (Optional)
                      - generic [ref=f1e371]: 0/500
                    - 'textbox "Example: Contains dairy, gluten, nuts..." [ref=f1e372]'
                  - generic [ref=f1e374] [cursor=pointer]:
                    - checkbox "In Stock & Live on Storefront" [checked] [ref=f1e375]
                    - generic [ref=f1e376]: In Stock & Live on Storefront
                - generic [ref=f1e377]:
                  - generic [ref=f1e378]:
                    - generic [ref=f1e379]: Main Product Photo *
                    - button [ref=f1e381] [cursor=pointer]:
                      - paragraph [ref=f1e385]: Click to replace main cake photo
                      - paragraph [ref=f1e386]: JPG, PNG, WebP up to 5MB
                    - generic [ref=f1e387]:
                      - generic [ref=f1e388]:
                        - img "Preview" [ref=f1e390]
                        - generic [ref=f1e391]:
                          - generic [ref=f1e392]: Main photo ready
                          - text: Shown on catalog & checkout
                      - button "Remove" [ref=f1e393] [cursor=pointer]
                  - generic [ref=f1e394]:
                    - generic [ref=f1e395]:
                      - generic [ref=f1e396]: Alternative Photos (0/3)
                      - generic [ref=f1e402]: Angles & slices
                    - paragraph [ref=f1e403]: Upload up to 3 photos (maximum 5 MB each).
                    - button "Upload Additional Photo (0/3)" [ref=f1e405] [cursor=pointer]
                  - generic [ref=f1e410]:
                    - generic [ref=f1e411]:
                      - generic [ref=f1e412]: Sizes & Flavours Variants
                      - generic [ref=f1e418]: Live price alignment
                    - generic [ref=f1e419]:
                      - generic [ref=f1e420]: "Quick Add:"
                      - button "+ 500g" [ref=f1e421] [cursor=pointer]
                      - button "+ 1 kg" [ref=f1e422] [cursor=pointer]
                      - button "+ 1.5 kg" [ref=f1e423] [cursor=pointer]
                      - button "+ 2 kg" [ref=f1e424] [cursor=pointer]
                    - generic [ref=f1e425]:
                      - generic [ref=f1e426]:
                        - generic [ref=f1e429]:
                          - generic [ref=f1e430]: 500g
                          - generic [ref=f1e431]: Primary / Base
                        - generic [ref=f1e432]:
                          - generic [ref=f1e433]:
                            - generic [ref=f1e434]: ₹
                            - spinbutton "Edit variant price (syncs automatically)" [ref=f1e435]: "450"
                          - button "Remove variant" [ref=f1e436] [cursor=pointer]
                      - generic [ref=f1e440]:
                        - generic [ref=f1e441]: 1 kg
                        - generic [ref=f1e445]:
                          - generic [ref=f1e446]:
                            - generic [ref=f1e447]: ₹
                            - spinbutton "Edit variant price (syncs automatically)" [ref=f1e448]: "850"
                          - button "Remove variant" [ref=f1e449] [cursor=pointer]
                    - generic [ref=f1e453]:
                      - generic [ref=f1e454]: "Add Custom Variant:"
                      - generic [ref=f1e455]:
                        - textbox "Variant (e.g. 1.5 kg)" [active] [ref=f1e456]: 1.5 kg
                        - spinbutton "Price (₹)" [ref=f1e457]
                        - spinbutton "Compare (₹)" [ref=f1e458]
                      - generic [ref=f1e459]:
                        - button "Photo" [ref=f1e460] [cursor=pointer]
                        - textbox "Optional notes..." [ref=f1e465]
                        - button "+ Add" [ref=f1e466] [cursor=pointer]
                    - generic [ref=f1e467]:
                      - generic [ref=f1e468]: "Product Add-ons (Optional):"
                      - generic [ref=f1e469]:
                        - textbox "Add-on (e.g. Gold Topper)" [ref=f1e470]
                        - spinbutton "Add-on Price (₹)" [ref=f1e471]
                        - button "Add Add-on" [ref=f1e472] [cursor=pointer]
                  - generic [ref=f1e473]:
                    - generic [ref=f1e474]:
                      - generic [ref=f1e475]: Product Badges
                      - generic [ref=f1e480]: Highlights
                    - generic [ref=f1e481]:
                      - generic [ref=f1e482]:
                        - generic [ref=f1e483]: ★ 100% Pure Veg
                        - button [ref=f1e484] [cursor=pointer]
                      - generic [ref=f1e488]:
                        - generic [ref=f1e489]: ★ Zero Artificial Flavors
                        - button [ref=f1e490] [cursor=pointer]
                      - generic [ref=f1e494]:
                        - generic [ref=f1e495]: ★ Baked Fresh Daily
                        - button [ref=f1e496] [cursor=pointer]
                    - generic [ref=f1e500]:
                      - textbox "e.g. 100% Pure Butter, Zero Preservatives" [ref=f1e501]
                      - button "Add" [ref=f1e502] [cursor=pointer]
              - generic [ref=f1e503]:
                - button "Cancel" [ref=f1e504] [cursor=pointer]
                - button "Publish Cake to Catalog" [ref=f1e505] [cursor=pointer]
  - generic [ref=f1e506]:
    - paragraph [ref=f1e509]: Original compare-at price must be greater than the selling price to show a discount.
    - button [ref=f1e510] [cursor=pointer]
  - alert [ref=f1e514]
```

# Test source

```ts
  1   | import { test, expect } from '../fixtures/auth.fixture';
  2   | import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';
  3   | import { E2E_API_URL } from '../helpers/test-accounts';
  4   | 
  5   | test.describe('R-03.4.4 Owner Product Management (CRUD, Variants & Stock)', () => {
  6   |   test('validates, creates with variants, edits, persists across reload, and deletes a synthetic product', async ({
  7   |     ownerAuth,
  8   |     request,
  9   |   }) => {
  10  |     test.setTimeout(90_000);
  11  |     const seed = await ensureE2eCatalogSeeded(request);
  12  |     const { page, session } = ownerAuth;
  13  | 
  14  |     const uniqueSuffix = Date.now().toString().slice(-5);
  15  |     const createdName = `E2E Praline Cake ${uniqueSuffix}`;
  16  |     const editedName = `E2E Praline Deluxe ${uniqueSuffix}`;
  17  | 
  18  |     await page.goto('/dashboard/owner/products');
  19  |     await expect(page.getByText('E2E Belgian Truffle Cake').first()).toBeVisible();
  20  | 
  21  |     // 1. Open modal and verify compare-at price validation
  22  |     await page.getByRole('button', { name: /Add Cake/i }).click();
  23  |     await page.getByPlaceholder('e.g. Belgian Dark Truffle').fill(createdName);
  24  |     await page.getByPlaceholder('e.g. 550 (Optional)').fill('100');
  25  |     await page.getByRole('button', { name: 'Publish Cake to Catalog' }).click();
  26  |     await expect(
  27  |       page.getByText('Original compare-at price must be greater than the selling price to show a discount.')
  28  |     ).toBeVisible();
  29  | 
  30  |     // Fix compare-at price & add custom variant
  31  |     await page.getByPlaceholder('e.g. 550 (Optional)').fill('');
  32  |     await page.getByPlaceholder('Variant (e.g. 1.5 kg)').fill('1.5 kg');
> 33  |     await page.getByPlaceholder('Price (₹)').fill('1250');
      |                                              ^ Error: locator.fill: Error: strict mode violation: getByPlaceholder('Price (₹)') resolved to 2 elements:
  34  |     await page.getByRole('button', { name: '+ Add' }).click();
  35  |     await expect(page.getByText('1.5 kg').first()).toBeVisible();
  36  | 
  37  |     await page.getByRole('button', { name: 'Publish Cake to Catalog' }).click();
  38  |     await expect(page.getByText(createdName).first()).toBeVisible();
  39  | 
  40  |     // Reload and confirm persistence in UI and API
  41  |     await page.reload();
  42  |     await expect(page.getByText(createdName).first()).toBeVisible();
  43  | 
  44  |     const listRes = await request.get(`${E2E_API_URL}/api/owner/products?search=${encodeURIComponent(createdName)}`, {
  45  |       headers: { Authorization: `Bearer ${session.token}` },
  46  |     });
  47  |     expect(listRes.ok()).toBe(true);
  48  |     const listBody = (await listRes.json()) as { content: Array<{ id: number; name: string }> };
  49  |     const createdProduct = listBody.content.find((p) => p.name === createdName);
  50  |     expect(createdProduct).toBeTruthy();
  51  | 
  52  |     // 2. Edit product name & remove a variant
  53  |     const row = page.locator('tr', { hasText: createdName }).first();
  54  |     await row.getByTitle('Edit Cake').click();
  55  |     const nameInput = page.getByPlaceholder('e.g. Belgian Dark Truffle');
  56  |     await nameInput.fill(editedName);
  57  | 
  58  |     const removeVariantBtns = page.getByTitle('Remove variant');
  59  |     if ((await removeVariantBtns.count()) > 1) {
  60  |       await removeVariantBtns.last().click();
  61  |     }
  62  | 
  63  |     await page.getByRole('button', { name: 'Save Changes' }).click();
  64  |     await expect(page.getByText(editedName).first()).toBeVisible();
  65  | 
  66  |     await page.reload();
  67  |     await expect(page.getByText(editedName).first()).toBeVisible();
  68  | 
  69  |     // 3. Delete product via confirmation dialog and verify storefront blocks purchase
  70  |     const editedRow = page.locator('tr', { hasText: editedName }).first();
  71  |     await editedRow.getByTitle('Delete Cake').click();
  72  |     await expect(page.getByText('Delete Product?')).toBeVisible();
  73  |     await page.getByRole('button', { name: 'Confirm Delete' }).click();
  74  | 
  75  |     await expect(page.getByText(editedName)).toHaveCount(0);
  76  | 
  77  |     await page.goto(`/shop/${seed.shopId}/product/${createdProduct!.id}`);
  78  |     await expect(page.getByText(/unavailable|not found|Something went wrong/i).first()).toBeVisible();
  79  |   });
  80  | 
  81  |   test('toggles stock availability and reflects unavailable status on customer storefront', async ({
  82  |     ownerAuth,
  83  |     request,
  84  |   }) => {
  85  |     const seed = await ensureE2eCatalogSeeded(request);
  86  |     const { page, session } = ownerAuth;
  87  | 
  88  |     const tempName = `E2E Stock Toggle Cake ${Date.now().toString().slice(-5)}`;
  89  |     const createRes = await request.post(`${E2E_API_URL}/api/owner/products`, {
  90  |       headers: { Authorization: `Bearer ${session.token}` },
  91  |       data: {
  92  |         name: tempName,
  93  |         description: 'Synthetic product for stock toggle verification',
  94  |         price: 600,
  95  |         isEggless: true,
  96  |         inStock: true,
  97  |         availability: true,
  98  |       },
  99  |     });
  100 |     expect(createRes.ok()).toBe(true);
  101 |     const created = (await createRes.json()) as { id: number };
  102 | 
  103 |     try {
  104 |       await page.goto('/dashboard/owner/products');
  105 |       const row = page.locator('tr', { hasText: tempName }).first();
  106 |       await expect(row).toBeVisible();
  107 | 
  108 |       // Toggle stock off
  109 |       await row.getByTitle('Click to toggle stock').click();
  110 |       await expect(row.getByText(/Out of Stock|Sold Out/i).first()).toBeVisible();
  111 | 
  112 |       // Storefront blocks unavailable product
  113 |       await page.goto(`/shop/${seed.shopId}/product/${created.id}`);
  114 |       await expect(page.getByText(/Product is currently unavailable/i).first()).toBeVisible();
  115 |       await expect(page.getByRole('button', { name: /Add to (Basket|Cart)/i })).toHaveCount(0);
  116 |     } finally {
  117 |       await request.delete(`${E2E_API_URL}/api/owner/products/${created.id}`, {
  118 |         headers: { Authorization: `Bearer ${session.token}` },
  119 |       });
  120 |     }
  121 |   });
  122 | });
  123 | 
```