import { describe, expect, it } from 'vitest';
import {
  calculateSubscriptionDaysRemaining,
  getSubscriptionHeaderInfo,
} from '@/lib/utils/subscription';
import type { SubscriptionRecord } from '@/types/owner';

describe('lib/utils/subscription (Test A: Real TypeScript module)', () => {
  it('calculates calendar days remaining accurately regardless of time-of-day', () => {
    const now = new Date(2026, 11, 2, 23, 55, 0); // 2026-12-02 local
    expect(calculateSubscriptionDaysRemaining('2026-12-12T00:05:00Z', now)).toBe(10);
    expect(calculateSubscriptionDaysRemaining('2026-12-02', now)).toBe(0);
    expect(calculateSubscriptionDaysRemaining(null, now)).toBeNull();
    expect(calculateSubscriptionDaysRemaining('invalid-date', now)).toBeNull();
  });

  it('resolves ACTIVE subscription header metadata using backend status and expiryDate', () => {
    const now = new Date(2026, 11, 2); // 2026-12-02
    const activeSub: SubscriptionRecord = {
      id: 1,
      status: 'ACTIVE',
      expiryDate: '2026-12-17T10:00:00',
      autoRenew: false,
      amount: 350,
      createdAt: '2026-11-17T10:00:00',
      updatedAt: '2026-11-17T10:00:00',
    };

    const info = getSubscriptionHeaderInfo(activeSub, 'ACTIVE', now, 'SHOP_OWNER', true);
    expect(info.status).toBe('ACTIVE');
    expect(info.badgeVariant).toBe('success');
    expect(info.badgeLabel).toBe('ACTIVE');
    expect(info.daysRemaining).toBe(15);
    expect(info.daysRemainingText).toContain('15');
  });

  it('returns ADMIN_VIEW when userRole is ADMIN and hasShop is false', () => {
    const info = getSubscriptionHeaderInfo(null, null, new Date(2026, 11, 2), 'ROLE_ADMIN', false);
    expect(info.status).toBe('ADMIN_VIEW');
    expect(info.badgeLabel).toBe('ADMIN VIEW');
    expect(info.daysRemaining).toBeNull();
  });
});
