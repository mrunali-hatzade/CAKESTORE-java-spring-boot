import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { CustomerAuthProvider, useCustomerAuth } from '@/lib/auth/CustomerAuthContext';

function CustomerAuthConsumer() {
  const { isAuthenticated, isLoading, phone, token, requestOtp, verifyOtp, logout, getToken } =
    useCustomerAuth();

  return (
    <div>
      <span data-testid="loading">{String(isLoading)}</span>
      <span data-testid="authenticated">{String(isAuthenticated)}</span>
      <span data-testid="phone">{phone ?? 'none'}</span>
      <span data-testid="token">{token ?? 'none'}</span>
      <span data-testid="stored-token">{getToken() ?? 'none'}</span>
      <button type="button" onClick={() => requestOtp('09876543210', 'cust@test.com')}>
        Request OTP
      </button>
      <button type="button" onClick={() => verifyOtp('+91 9876543210', '123456')}>
        Verify OTP
      </button>
      <button type="button" onClick={() => logout()}>
        Customer Logout
      </button>
    </div>
  );
}

describe('lib/auth/CustomerAuthContext', () => {
  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
  });

  it('normalizes phone on requestOtp/verifyOtp and stores guest token in sessionStorage', async () => {
    const user = userEvent.setup();
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            channel: 'EMAIL',
            deliveryTarget: 'c***@test.com',
            smsConfigured: false,
            emailConfigured: true,
            message: 'Sent',
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        )
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ token: 'guest-otp-jwt-789' }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      );
    vi.stubGlobal('fetch', fetchMock);

    render(
      <CustomerAuthProvider>
        <CustomerAuthConsumer />
      </CustomerAuthProvider>
    );

    await waitFor(() => expect(screen.getByTestId('loading')).toHaveTextContent('false'));

    await user.click(screen.getByRole('button', { name: 'Request OTP' }));
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(fetchMock.mock.calls[0][0]).toBe(
      'http://localhost:8080/api/customer/storefront/tracking/request-otp'
    );
    expect(JSON.parse(fetchMock.mock.calls[0][1].body as string)).toEqual({
      phone: '9876543210',
      email: 'cust@test.com',
    });

    await user.click(screen.getByRole('button', { name: 'Verify OTP' }));
    await waitFor(() => expect(screen.getByTestId('authenticated')).toHaveTextContent('true'));

    expect(screen.getByTestId('phone')).toHaveTextContent('9876543210');
    expect(screen.getByTestId('token')).toHaveTextContent('guest-otp-jwt-789');
    expect(sessionStorage.getItem('cakeStoreGuestToken')).toBe('guest-otp-jwt-789');
    expect(sessionStorage.getItem('cakeStoreGuestPhone')).toBe('9876543210');
    expect(localStorage.getItem('cakestore_token')).toBeNull();
  });

  it('restores guest session from sessionStorage and logout() clears only guest keys', async () => {
    const user = userEvent.setup();
    sessionStorage.setItem('cakeStoreGuestToken', 'existing-guest-jwt');
    sessionStorage.setItem('cakeStoreGuestPhone', '+919876543210');
    localStorage.setItem('cakestore_token', 'owner-jwt-must-remain');
    localStorage.setItem('cakestore_user', JSON.stringify({ id: 5, role: 'SHOP_OWNER' }));

    render(
      <CustomerAuthProvider>
        <CustomerAuthConsumer />
      </CustomerAuthProvider>
    );

    await waitFor(() => expect(screen.getByTestId('authenticated')).toHaveTextContent('true'));
    expect(screen.getByTestId('phone')).toHaveTextContent('9876543210');
    expect(screen.getByTestId('stored-token')).toHaveTextContent('existing-guest-jwt');

    await user.click(screen.getByRole('button', { name: 'Customer Logout' }));

    await waitFor(() => expect(screen.getByTestId('authenticated')).toHaveTextContent('false'));
    expect(sessionStorage.getItem('cakeStoreGuestToken')).toBeNull();
    expect(sessionStorage.getItem('cakeStoreGuestPhone')).toBeNull();
    expect(localStorage.getItem('cakestore_token')).toBe('owner-jwt-must-remain');
    expect(localStorage.getItem('cakestore_user')).not.toBeNull();
  });
});
