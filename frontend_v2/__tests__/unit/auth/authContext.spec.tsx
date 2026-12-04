import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { AuthProvider, useAuth } from '@/lib/auth/AuthContext';

function AuthConsumer() {
  const { user, token, isAuthenticated, isLoading, login, logout, hasRole } = useAuth();
  return (
    <div>
      <span data-testid="loading">{String(isLoading)}</span>
      <span data-testid="authenticated">{String(isAuthenticated)}</span>
      <span data-testid="email">{user?.email ?? 'none'}</span>
      <span data-testid="role">{user?.role ?? 'none'}</span>
      <span data-testid="token">{token ?? 'none'}</span>
      <span data-testid="is-owner">{String(hasRole('ROLE_SHOP_OWNER'))}</span>
      <button
        type="button"
        onClick={() => login({ email: 'owner@test.com', password: 'Password123!' })}
      >
        Login
      </button>
      <button type="button" onClick={() => logout()}>
        Logout
      </button>
    </div>
  );
}

describe('lib/auth/AuthContext', () => {
  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
  });

  it('starts unauthenticated when localStorage is empty and authenticates via login()', async () => {
    const user = userEvent.setup();
    const fetchMock = vi.fn().mockResolvedValueOnce(
      new Response(
        JSON.stringify({
          id: 42,
          email: 'owner@test.com',
          role: 'ROLE_SHOP_OWNER',
          shopId: 7,
          fullName: 'Test Owner',
          token: 'jwt-owner-xyz',
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      )
    );
    vi.stubGlobal('fetch', fetchMock);

    render(
      <AuthProvider>
        <AuthConsumer />
      </AuthProvider>
    );

    await waitFor(() => expect(screen.getByTestId('loading')).toHaveTextContent('false'));
    expect(screen.getByTestId('authenticated')).toHaveTextContent('false');

    await user.click(screen.getByRole('button', { name: 'Login' }));

    await waitFor(() => expect(screen.getByTestId('authenticated')).toHaveTextContent('true'));
    expect(screen.getByTestId('email')).toHaveTextContent('owner@test.com');
    expect(screen.getByTestId('role')).toHaveTextContent('ROLE_SHOP_OWNER');
    expect(screen.getByTestId('is-owner')).toHaveTextContent('true');
    expect(localStorage.getItem('cakestore_token')).toBe('jwt-owner-xyz');
    expect(JSON.parse(localStorage.getItem('cakestore_user') || '{}')).toMatchObject({
      id: 42,
      shopId: 7,
      role: 'ROLE_SHOP_OWNER',
    });
  });

  it('restores session from localStorage on mount and clears corrupted JSON safely', async () => {
    localStorage.setItem('cakestore_token', 'restored-jwt');
    localStorage.setItem(
      'cakestore_user',
      JSON.stringify({ id: 9, email: 'admin@test.com', role: 'ROLE_ADMIN', fullName: 'Admin' })
    );

    const { unmount } = render(
      <AuthProvider>
        <AuthConsumer />
      </AuthProvider>
    );

    await waitFor(() => expect(screen.getByTestId('authenticated')).toHaveTextContent('true'));
    expect(screen.getByTestId('email')).toHaveTextContent('admin@test.com');
    expect(screen.getByTestId('token')).toHaveTextContent('restored-jwt');
    unmount();

    localStorage.setItem('cakestore_token', 'corrupt-jwt');
    localStorage.setItem('cakestore_user', '{invalid-json');

    render(
      <AuthProvider>
        <AuthConsumer />
      </AuthProvider>
    );

    await waitFor(() => expect(screen.getByTestId('loading')).toHaveTextContent('false'));
    expect(screen.getByTestId('authenticated')).toHaveTextContent('false');
    expect(localStorage.getItem('cakestore_token')).toBeNull();
    expect(localStorage.getItem('cakestore_user')).toBeNull();
  });

  it('clears owner auth on logout() even if backend logout fails without touching guest token', async () => {
    const user = userEvent.setup();
    localStorage.setItem('cakestore_token', 'owner-jwt');
    localStorage.setItem(
      'cakestore_user',
      JSON.stringify({ id: 1, email: 'owner@test.com', role: 'ROLE_SHOP_OWNER' })
    );
    sessionStorage.setItem('cakeStoreGuestToken', 'guest-jwt-preserve');

    vi.stubGlobal('fetch', vi.fn().mockRejectedValueOnce(new Error('Network down')));

    render(
      <AuthProvider>
        <AuthConsumer />
      </AuthProvider>
    );

    await waitFor(() => expect(screen.getByTestId('authenticated')).toHaveTextContent('true'));
    await user.click(screen.getByRole('button', { name: 'Logout' }));

    await waitFor(() => expect(screen.getByTestId('authenticated')).toHaveTextContent('false'));
    expect(localStorage.getItem('cakestore_token')).toBeNull();
    expect(localStorage.getItem('cakestore_user')).toBeNull();
    expect(sessionStorage.getItem('cakeStoreGuestToken')).toBe('guest-jwt-preserve');
  });
});
