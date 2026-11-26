import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';

const FRONTEND_ROOT = path.resolve(process.cwd());

describe('Phase 2.10.8B Slice 1: Customer Payment Containment', () => {
  it('StorefrontCheckoutTab disables Pay Online selection and preserves COD/Pickup', () => {
    const checkoutPath = path.join(
      FRONTEND_ROOT,
      'components/customer/storefront/tabs/StorefrontCheckoutTab.tsx'
    );
    const content = fs.readFileSync(checkoutPath, 'utf8');

    // Online payment button must NOT be selectable
    assert.equal(
      content.includes("setPaymentMethod('ONLINE')"),
      false,
      'StorefrontCheckoutTab must not allow switching paymentMethod to ONLINE during containment'
    );

    // Must display unavailable indicator and message
    assert.match(content, /aria-disabled="true"/);
    assert.match(content, /Online payment is currently unavailable for this bakery/);

    // COD and Pickup must remain intact
    assert.match(content, /setPaymentMethod\('COD'\)/);
    assert.match(content, /Pay on Delivery \(COD\)/);
    assert.match(content, /Pay at Bakery Counter/);
  });

  it('Owner subscription payment API remains intact and separate', () => {
    const ownerApiPath = path.join(FRONTEND_ROOT, 'lib/api/owner.ts');
    const ownerApiContent = fs.readFileSync(ownerApiPath, 'utf8');

    assert.match(ownerApiContent, /\/api\/owner\/payments\/initiate-subscription/);
    assert.match(ownerApiContent, /\/api\/owner\/payments\/verify-subscription/);
  });
});
