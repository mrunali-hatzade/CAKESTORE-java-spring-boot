import { describe, expect, it } from 'vitest';
import {
  calculateSubscriptionDaysRemaining,
  formatSubscriptionDate,
  getSubscriptionHeaderInfo,
  isSubscriptionExpiredAt,
  parseSubscriptionUtcDate,
} from '@/lib/utils/subscription';
import type { SubscriptionRecord } from '@/types/owner';

describe('lib/utils/subscription', () => {
  it('parses offset-less backend LocalDateTime strings strictly as UTC', () => {
    const parsed = parseSubscriptionUtcDate('2026-12-30T14:00:00');
    expect(parsed).not.toBeNull();
    expect(parsed!.toISOString()).toBe('2026-12-30T14:00:00.000Z');

    const withZ = parseSubscriptionUtcDate('2026-12-30T14:00:00Z');
    expect(withZ!.toISOString()).toBe('2026-12-30T14:00:00.000Z');

    const dateOnly = parseSubscriptionUtcDate('2026-12-02');
    expect(dateOnly!.toISOString()).toBe('2026-12-02T00:00:00.000Z');

    expect(parseSubscriptionUtcDate(null)).toBeNull();
    expect(parseSubscriptionUtcDate('')).toBeNull();
    expect(parseSubscriptionUtcDate('invalid-date')).toBeNull();
  });

  it('formats UTC dates for display and handles null/invalid safely', () => {
    const formatted = formatSubscriptionDate('2026-12-30T14:00:00');
    expect(formatted).toContain('2026');
    expect(formatSubscriptionDate(null)).toBe('—');
    expect(formatSubscriptionDate('bad-date')).toBe('—');
  });

  it('evaluates exact UTC expiry boundary (expiryDate <= now is expired)', () => {
    const expiry = '2026-12-20T10:00:00';
    expect(isSubscriptionExpiredAt(expiry, new Date('2026-12-20T09:59:59Z'))).toBe(false);
    expect(isSubscriptionExpiredAt(expiry, new Date('2026-12-20T10:00:00Z'))).toBe(true);
    expect(isSubscriptionExpiredAt(expiry, new Date('2026-12-20T10:00:01Z'))).toBe(true);
  });

  it('calculates UTC calendar days remaining accurately regardless of local time-of-day', () => {
    const now = new Date('2026-12-02T23:55:00Z');
    expect(calculateSubscriptionDaysRemaining('2026-12-12T00:05:00', now)).toBe(10);
    expect(calculateSubscriptionDaysRemaining('2026-12-02T23:59:00', now)).toBe(0);
    expect(calculateSubscriptionDaysRemaining(null, now)).toBeNull();
    expect(calculateSubscriptionDaysRemaining('invalid-date', now)).toBeNull();
  });

  it('resolves ACTIVE, PENDING CANCELLATION, EXPIRED-by-timestamp, INACTIVE, and SUSPENDED header states', () => {
    const now = new Date('2026-12-02T12:00:00Z');
    const baseSub: SubscriptionRecord = {
      id: 1,
      status: 'ACTIVE',
      expiryDate: '2026-12-17T10:00:00',
      autoRenew: false,
      amount: 350,
      createdAt: '2026-11-17T10:00:00',
      updatedAt: '2026-11-17T10:00:00',
    };

    const activeInfo = getSubscriptionHeaderInfo(baseSub, 'ACTIVE', now, 'SHOP_OWNER', true);
    expect(activeInfo.status).toBe('ACTIVE');
    expect(activeInfo.badgeVariant).toBe('success');
    expect(activeInfo.badgeLabel).toBe('ACTIVE');
    expect(activeInfo.daysRemaining).toBe(15);

    const cancelledInfo = getSubscriptionHeaderInfo(
      { ...baseSub, cancelledAt: '2026-12-01T08:00:00' },
      'ACTIVE',
      now,
      'SHOP_OWNER',
      true
    );
    expect(cancelledInfo.badgeVariant).toBe('warning');
    expect(cancelledInfo.badgeLabel).toBe('PENDING CANCELLATION');
    expect(cancelledInfo.daysRemainingText).toContain('15');

    const expiredByClock = getSubscriptionHeaderInfo(
      { ...baseSub, expiryDate: '2026-12-02T11:59:59' },
      'ACTIVE',
      now,
      'SHOP_OWNER',
      true
    );
    expect(expiredByClock.status).toBe('EXPIRED');
    expect(expiredByClock.badgeVariant).toBe('error');

    const inactiveInfo = getSubscriptionHeaderInfo(null, 'INACTIVE', now, 'SHOP_OWNER', true);
    expect(inactiveInfo.status).toBe('INACTIVE');
    expect(inactiveInfo.badgeLabel).toBe('INACTIVE');

    const suspendedInfo = getSubscriptionHeaderInfo(baseSub, 'SUSPENDED', now, 'SHOP_OWNER', true);
    expect(suspendedInfo.status).toBe('SUSPENDED');
    expect(suspendedInfo.badgeVariant).toBe('error');
  });

  it('returns ADMIN_VIEW when userRole is ADMIN and hasShop is false', () => {
    const info = getSubscriptionHeaderInfo(null, null, new Date('2026-12-02T12:00:00Z'), 'ROLE_ADMIN', false);
    expect(info.status).toBe('ADMIN_VIEW');
    expect(info.badgeLabel).toBe('ADMIN VIEW');
    expect(info.daysRemaining).toBeNull();
  });
});
