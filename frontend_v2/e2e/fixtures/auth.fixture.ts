import { BrowserContext, Page, test as base } from '@playwright/test';
import {
  applyCustomerSessionToPage,
  authenticateCustomerViaOtp,
  CustomerSession,
} from '../helpers/customer-auth';
import { applyStaffSessionToPage, authenticateOwner, StaffSession } from '../helpers/owner-auth';
import { authenticateAdmin } from '../helpers/admin-auth';

export interface RolePageFixture {
  context: BrowserContext;
  page: Page;
}

type AuthFixtures = {
  customerAuth: RolePageFixture & { session: CustomerSession };
  ownerAuth: RolePageFixture & { session: StaffSession };
  adminAuth: RolePageFixture & { session: StaffSession };
};

export const test = base.extend<AuthFixtures>({
  customerAuth: async ({ browser, request }, use) => {
    const context = await browser.newContext();
    const page = await context.newPage();
    const session = await authenticateCustomerViaOtp(request);
    await applyCustomerSessionToPage(page, session);
    await use({ context, page, session });
    await context.close();
  },

  ownerAuth: async ({ browser, request }, use) => {
    const context = await browser.newContext();
    const page = await context.newPage();
    const session = await authenticateOwner(request);
    await applyStaffSessionToPage(page, session);
    await use({ context, page, session });
    await context.close();
  },

  adminAuth: async ({ browser, request }, use) => {
    const context = await browser.newContext();
    const page = await context.newPage();
    const session = await authenticateAdmin(request);
    await applyStaffSessionToPage(page, session);
    await use({ context, page, session });
    await context.close();
  },
});

export { expect } from '@playwright/test';
