import type { SubscriptionRecord, SubscriptionStatusType } from '@/types/owner';

/**
 * Parses a backend subscription timestamp string as UTC.
 * Backend LocalDateTime values are stored and serialized in UTC without a 'Z' suffix.
 */
export function parseSubscriptionUtcDate(dateStr?: string | null): Date | null {
  if (!dateStr || typeof dateStr !== 'string') return null;
  const trimmed = dateStr.trim();
  if (!trimmed) return null;

  // Date-only (YYYY-MM-DD) -> midnight UTC
  if (/^\d{4}-\d{2}-\d{2}$/.test(trimmed)) {
    const parsed = new Date(`${trimmed}T00:00:00Z`);
    return isNaN(parsed.getTime()) ? null : parsed;
  }

  // Normalize space separator to 'T'
  const isoNormalized = trimmed.replace(' ', 'T');
  // Append 'Z' when no explicit timezone offset ('Z' or +/-HH:MM or +/-HHMM) is present
  const hasOffset = /(?:Z|[+-]\d{2}:?\d{2})$/i.test(isoNormalized);
  const utcIso = hasOffset ? isoNormalized : `${isoNormalized}Z`;
  const parsed = new Date(utcIso);
  return isNaN(parsed.getTime()) ? null : parsed;
}

/**
 * Formats a UTC subscription timestamp for display in the browser's local timezone.
 */
export function formatSubscriptionDate(
  dateStr?: string | null,
  options: Intl.DateTimeFormatOptions = { day: 'numeric', month: 'short', year: 'numeric' }
): string {
  const parsed = parseSubscriptionUtcDate(dateStr);
  if (!parsed) return '—';
  return parsed.toLocaleDateString('en-IN', options);
}

/**
 * Exact UTC expiry check: valid only while expiryDate > now.
 */
export function isSubscriptionExpiredAt(
  expiryDateStr?: string | null,
  now: Date = new Date()
): boolean {
  const parsed = parseSubscriptionUtcDate(expiryDateStr);
  if (!parsed) return false;
  return parsed.getTime() <= now.getTime();
}

/**
 * Calculates remaining calendar days from current UTC date to subscription UTC expiry date.
 */
export function calculateSubscriptionDaysRemaining(
  expiryDateStr?: string | null,
  now: Date = new Date()
): number | null {
  const parsed = parseSubscriptionUtcDate(expiryDateStr);
  if (!parsed) return null;

  const todayUtc = Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate());
  const targetUtc = Date.UTC(parsed.getUTCFullYear(), parsed.getUTCMonth(), parsed.getUTCDate());

  const diffMs = targetUtc - todayUtc;
  return Math.round(diffMs / (1000 * 60 * 60 * 24));
}

export interface SubscriptionHeaderInfo {
  status: SubscriptionStatusType | string;
  badgeVariant: 'default' | 'success' | 'warning' | 'error';
  badgeLabel: string;
  daysRemainingText: string;
  daysRemaining: number | null;
}

/**
 * Resolves the display metadata for the Owner Dashboard header subscription indicator.
 * Strictly adheres to backend SubscriptionStatus enum values and domain rules.
 */
export function getSubscriptionHeaderInfo(
  subscription: SubscriptionRecord | null,
  shopStatus?: string | null,
  nowOverride?: Date,
  userRole?: string | null,
  hasShop: boolean = true
): SubscriptionHeaderInfo {
  const now = nowOverride ?? new Date();

  if ((userRole === 'ROLE_ADMIN' || userRole === 'ADMIN' || String(userRole).includes('ADMIN')) && !hasShop) {
    return {
      status: 'ADMIN_VIEW',
      badgeVariant: 'default',
      badgeLabel: 'ADMIN VIEW',
      daysRemainingText: 'Platform Administrator',
      daysRemaining: null,
    };
  }

  const normalizedShopStatus = shopStatus ? shopStatus.toUpperCase() : null;
  let rawStatus = (subscription?.status || normalizedShopStatus || (!hasShop ? 'NO_SHOP' : 'NO_PLAN')).toUpperCase();

  // Suspended shop overrides active subscription operational state in header
  if (normalizedShopStatus === 'SUSPENDED') {
    rawStatus = 'SUSPENDED';
  }

  const expiredByTimestamp =
    (rawStatus === 'ACTIVE' || rawStatus === 'EXPIRING_SOON' || rawStatus === 'GRACE_PERIOD') &&
    isSubscriptionExpiredAt(subscription?.expiryDate, now);

  if (expiredByTimestamp) {
    rawStatus = 'EXPIRED';
  }

  const daysRemaining = calculateSubscriptionDaysRemaining(subscription?.expiryDate, now);
  const isCancellationScheduled = rawStatus === 'ACTIVE' && Boolean(subscription?.cancelledAt);

  let badgeVariant: 'default' | 'success' | 'warning' | 'error' = 'default';
  let badgeLabel = rawStatus.replace(/_/g, ' ');

  if (isCancellationScheduled) {
    badgeVariant = 'warning';
    badgeLabel = 'PENDING CANCELLATION';
  } else {
    switch (rawStatus) {
      case 'ACTIVE':
        badgeVariant = 'success';
        break;
      case 'EXPIRING_SOON':
      case 'GRACE_PERIOD':
        badgeVariant = 'warning';
        break;
      case 'EXPIRED':
      case 'SUSPENDED':
        badgeVariant = 'error';
        break;
      case 'NO_PLAN':
      case 'PENDING':
        badgeVariant = 'warning';
        break;
      case 'INACTIVE':
      case 'NO_SHOP':
      case 'CANCELLED':
      default:
        badgeVariant = 'default';
        break;
    }
  }

  let daysRemainingText = '';

  switch (rawStatus) {
    case 'ACTIVE':
    case 'EXPIRING_SOON':
      if (daysRemaining !== null) {
        if (daysRemaining > 1) {
          daysRemainingText = isCancellationScheduled
            ? `Cancels in ${daysRemaining} days`
            : `${daysRemaining} days left in subscription`;
        } else if (daysRemaining === 1) {
          daysRemainingText = isCancellationScheduled
            ? 'Cancels in 1 day'
            : '1 day left in subscription';
        } else if (daysRemaining === 0) {
          daysRemainingText = isCancellationScheduled ? 'Cancels today' : 'Expires today';
        } else {
          daysRemainingText = 'Subscription expired';
        }
      } else {
        daysRemainingText = isCancellationScheduled ? 'Cancellation scheduled' : 'Active subscription';
      }
      break;

    case 'GRACE_PERIOD':
      if (daysRemaining !== null && daysRemaining > 1) {
        daysRemainingText = `${daysRemaining} days left in grace period`;
      } else if (daysRemaining === 1) {
        daysRemainingText = '1 day left in grace period';
      } else {
        daysRemainingText = 'In grace period';
      }
      break;

    case 'EXPIRED':
      daysRemainingText = 'Subscription expired';
      break;

    case 'SUSPENDED':
      daysRemainingText = 'Shop suspended';
      break;

    case 'INACTIVE':
      badgeLabel = 'INACTIVE';
      daysRemainingText = 'Shop inactive';
      break;

    case 'CANCELLED':
      daysRemainingText = 'Subscription cancelled';
      break;

    case 'PENDING':
      badgeLabel = 'PAYMENT REQUIRED';
      daysRemainingText = 'Payment required';
      break;

    case 'NO_PLAN':
      badgeLabel = 'NO PLAN';
      daysRemainingText = 'Subscription required';
      break;

    case 'NO_SHOP':
      badgeLabel = 'NO BAKERY';
      daysRemainingText = 'No bakery created yet';
      break;

    default:
      badgeLabel = 'NO PLAN';
      daysRemainingText = 'Subscription required';
      break;
  }

  return {
    status: rawStatus,
    badgeVariant,
    badgeLabel,
    daysRemainingText,
    daysRemaining,
  };
}
