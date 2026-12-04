import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  ApiError,
  apiClient,
  clearStoredToken,
  getStoredToken,
  setStoredToken,
} from '@/lib/api/client';

describe('lib/api/client', () => {
  const originalLocation = window.location;

  function mockWindowLocation(pathname: string) {
    Object.defineProperty(window, 'location', {
      configurable: true,
      writable: true,
      value: {
        ...originalLocation,
        pathname,
        href: `http://localhost:3000${pathname}`,
      },
    });
  }

  beforeEach(() => {
    vi.useFakeTimers();
    localStorage.clear();
    sessionStorage.clear();
    mockWindowLocation('/dashboard/owner');
  });

  afterEach(() => {
    vi.advanceTimersByTime(3500);
    vi.useRealTimers();
    Object.defineProperty(window, 'location', {
      configurable: true,
      writable: true,
      value: originalLocation,
    });
  });

  it('attaches cakestore_token for owner/admin endpoints and cakeStoreGuestToken for storefront/customer endpoints', async () => {
    setStoredToken('owner-jwt-123');
    sessionStorage.setItem('cakeStoreGuestToken', 'guest-jwt-456');

    const fetchMock = vi.fn().mockImplementation(() =>
      Promise.resolve(
        new Response(JSON.stringify({ ok: true }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      )
    );
    vi.stubGlobal('fetch', fetchMock);

    await apiClient.get('/api/owner/refunds', { params: { status: 'REQUESTED', empty: '' } });
    const [ownerUrl, ownerInit] = fetchMock.mock.calls[0];
    expect(ownerUrl).toBe('http://localhost:8080/api/owner/refunds?status=REQUESTED');
    expect((ownerInit.headers as Record<string, string>).Authorization).toBe('Bearer owner-jwt-123');

    await apiClient.get('/api/storefront/orders/ORD-1/refund-status');
    const [custUrl, custInit] = fetchMock.mock.calls[1];
    expect(custUrl).toBe('http://localhost:8080/api/storefront/orders/ORD-1/refund-status');
    expect((custInit.headers as Record<string, string>).Authorization).toBe('Bearer guest-jwt-456');
  });

  it('omits Authorization header when token is null or missing', async () => {
    setStoredToken('owner-jwt-123');
    const fetchMock = vi.fn().mockImplementation(() =>
      Promise.resolve(
        new Response(JSON.stringify({ ok: true }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      )
    );
    vi.stubGlobal('fetch', fetchMock);

    await apiClient.get('/api/owner/refunds', { token: null });
    const [, init] = fetchMock.mock.calls[0];
    expect((init.headers as Record<string, string>).Authorization).toBeUndefined();

    clearStoredToken();
    expect(getStoredToken()).toBeNull();
    await apiClient.get('/api/owner/refunds');
    const [, init2] = fetchMock.mock.calls[1];
    expect((init2.headers as Record<string, string>).Authorization).toBeUndefined();
  });

  it('handles 401 on protected endpoint by clearing owner tokens and redirecting without clearing guest token', async () => {
    localStorage.setItem('cakestore_token', 'expired-owner-jwt');
    localStorage.setItem('cakestore_user', JSON.stringify({ id: 1, role: 'SHOP_OWNER' }));
    sessionStorage.setItem('cakeStoreGuestToken', 'guest-jwt-keep');

    const fetchMock = vi.fn().mockResolvedValue(
      new Response(JSON.stringify({ message: 'Token expired' }), {
        status: 401,
        headers: { 'Content-Type': 'application/json' },
      })
    );
    vi.stubGlobal('fetch', fetchMock);

    await expect(apiClient.get('/api/owner/refunds')).rejects.toMatchObject({
      name: 'ApiError',
      status: 401,
      message: 'Token expired',
    });

    expect(localStorage.getItem('cakestore_token')).toBeNull();
    expect(localStorage.getItem('cakestore_user')).toBeNull();
    expect(sessionStorage.getItem('cakeStoreGuestToken')).toBe('guest-jwt-keep');
    expect(window.location.href).toBe(
      '/login?session_expired=true&redirect=%2Fdashboard%2Fowner'
    );
  });

  it('does not clear token or redirect on 401 from /api/auth/login or on 403 Forbidden', async () => {
    localStorage.setItem('cakestore_token', 'valid-owner-jwt');
    localStorage.setItem('cakestore_user', JSON.stringify({ id: 1, role: 'SHOP_OWNER' }));

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ error: 'Invalid credentials' }), {
          status: 401,
          headers: { 'Content-Type': 'application/json' },
        })
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ message: 'Forbidden' }), {
          status: 403,
          headers: { 'Content-Type': 'application/json' },
        })
      );
    vi.stubGlobal('fetch', fetchMock);

    await expect(apiClient.post('/api/auth/login', { email: 'a@b.com', password: 'bad' })).rejects.toMatchObject({
      status: 401,
      message: 'Invalid credentials',
    });
    expect(localStorage.getItem('cakestore_token')).toBe('valid-owner-jwt');
    expect(window.location.href).toBe('http://localhost:3000/dashboard/owner');

    await expect(apiClient.get('/api/admin/plans')).rejects.toMatchObject({
      status: 403,
      message: 'Forbidden',
    });
    expect(localStorage.getItem('cakestore_token')).toBe('valid-owner-jwt');
    expect(window.location.href).toBe('http://localhost:3000/dashboard/owner');
  });

  it('parses JSON validation errors, non-JSON text errors, 204 empty responses, and network failures', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ errors: [{ defaultMessage: 'Amount is required' }] }), {
          status: 400,
          headers: { 'Content-Type': 'application/json' },
        })
      )
      .mockResolvedValueOnce(
        new Response('Gateway Timeout Plain Text', {
          status: 504,
          headers: { 'Content-Type': 'text/plain' },
        })
      )
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
      .mockRejectedValueOnce(new TypeError('Failed to fetch'));
    vi.stubGlobal('fetch', fetchMock);

    await expect(apiClient.post('/api/owner/refunds', {})).rejects.toMatchObject({
      status: 400,
      message: 'Amount is required',
    });

    await expect(apiClient.get('/api/owner/refunds')).rejects.toMatchObject({
      status: 504,
      message: 'Gateway Timeout Plain Text',
    });

    const emptyRes = await apiClient.post('/api/owner/refunds/1/cancel');
    expect(emptyRes).toEqual({});

    await expect(apiClient.get('/api/owner/refunds')).rejects.toSatisfy(
      (err: unknown) => err instanceof ApiError && err.status === 500 && err.message === 'Failed to fetch'
    );
  });

  it('prevents duplicate redirects on concurrent 401s and recovers after the 3000ms lock resets', async () => {
    localStorage.setItem('cakestore_token', 'expired-jwt');
    let hrefAssignCount = 0;
    let currentHref = 'http://localhost:3000/admin/plans';

    Object.defineProperty(window, 'location', {
      configurable: true,
      get: () => ({
        pathname: '/admin/plans',
        get href() {
          return currentHref;
        },
        set href(val: string) {
          hrefAssignCount += 1;
          currentHref = val;
        },
      }),
    });

    const fetchMock = vi.fn().mockImplementation(() =>
      Promise.resolve(
        new Response(JSON.stringify({ message: 'Unauthorized' }), {
          status: 401,
          headers: { 'Content-Type': 'application/json' },
        })
      )
    );
    vi.stubGlobal('fetch', fetchMock);

    const results = await Promise.allSettled([
      apiClient.get('/api/admin/plans'),
      apiClient.get('/api/admin/shops'),
      apiClient.get('/api/admin/settings'),
    ]);

    expect(results.every((r) => r.status === 'rejected')).toBe(true);
    expect(hrefAssignCount).toBe(1);
    expect(currentHref).toBe('/login?session_expired=true&redirect=%2Fadmin%2Fplans');

    // Advance past the 3000ms lock reset and verify a subsequent 401 can handle expiration again
    vi.advanceTimersByTime(3000);
    localStorage.setItem('cakestore_token', 'second-expired-jwt');
    await expect(apiClient.get('/api/admin/plans')).rejects.toMatchObject({ status: 401 });
    expect(hrefAssignCount).toBe(2);
  });

  it('handles 401 on /api/storefront/ by clearing only guest sessionStorage and preserving owner localStorage', async () => {
    localStorage.setItem('cakestore_token', 'owner-jwt-preserve');
    localStorage.setItem('cakestore_user', JSON.stringify({ id: 1, role: 'SHOP_OWNER' }));
    sessionStorage.setItem('cakeStoreGuestToken', 'expired-guest-jwt');
    sessionStorage.setItem('cakeStoreGuestPhone', '9876543210');

    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        new Response(JSON.stringify({ message: 'Guest token expired' }), {
          status: 401,
          headers: { 'Content-Type': 'application/json' },
        })
      )
    );

    await expect(apiClient.get('/api/storefront/orders/ORD-1/refund-status')).rejects.toMatchObject({
      status: 401,
      message: 'Guest token expired',
    });

    expect(sessionStorage.getItem('cakeStoreGuestToken')).toBeNull();
    expect(sessionStorage.getItem('cakeStoreGuestPhone')).toBeNull();
    expect(localStorage.getItem('cakestore_token')).toBe('owner-jwt-preserve');
    expect(localStorage.getItem('cakestore_user')).not.toBeNull();
  });
});
