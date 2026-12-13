import { useSyncExternalStore } from 'react';

type SessionStatus = 'loading' | 'authenticated' | 'anonymous' | 'unavailable';

let accessToken: string | undefined;
let sessionStatus: SessionStatus = 'loading';
let refreshPromise: Promise<string | undefined> | undefined;
const listeners = new Set<() => void>();

export class ApiError extends Error {
  constructor(readonly status: number, readonly code: string, message: string, readonly retryAt?: number) {
    super(message);
  }
}

export type ErrorType<T> = ApiError & { readonly payload?: T };
type ApiRequestInit = RequestInit & { responseType?: 'blob' };

export function useSession() {
  return useSyncExternalStore(subscribe, () => sessionStatus);
}

function subscribe(listener: () => void) {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

function setStatus(status: SessionStatus) {
  sessionStatus = status;
  listeners.forEach((listener) => listener());
}

export function setSession(token?: string) {
  accessToken = token;
  setStatus(token ? 'authenticated' : 'anonymous');
}

export async function withSessionLock<T>(action: () => Promise<T>): Promise<T> {
  // Refresh tokens rotate on use. Serializing requests also protects other tabs.
  return navigator.locks ? await navigator.locks.request('config-shop-session', action) : action();
}

async function request<T>(url: string, { responseType, ...options }: ApiRequestInit, token?: string): Promise<T> {
  const headers = new Headers(options.headers);
  headers.set('Accept', responseType === 'blob' ? 'image/jpeg, image/png, application/json' : 'application/json');
  if (token) headers.set('Authorization', 'Bearer ' + token);
  const response = await fetch(url, { ...options, headers, credentials: 'same-origin' });

  if (!response.ok) {
    const payload = await response.json().catch(() => undefined);
    const message = response.status === 413 ? 'Файл превышает допустимый размер.'
      : 'Не удалось выполнить запрос. Попробуйте ещё раз.';
    const seconds = Number(response.headers.get('Retry-After'));
    const retryAt = Number.isSafeInteger(seconds) && seconds > 0 ? Date.now() + seconds * 1000 : undefined;
    throw new ApiError(response.status, payload?.error ?? 'request_failed', payload?.message ?? message, retryAt);
  }
  if (response.status === 204) return undefined as T;
  if (responseType === 'blob') return response.blob() as Promise<T>;
  return response.json() as Promise<T>;
}

export function restoreSession(): Promise<string | undefined> {
  if (!refreshPromise) {
    refreshPromise = withSessionLock(async () => {
      try {
        const session = await request<{ accessToken: string }>('/api/auth/refresh', {
          method: 'POST', headers: { 'X-CSRF-Protection': '1' },
        });
        setSession(session.accessToken);
        return session.accessToken;
      } catch (error) {
        if (error instanceof ApiError && error.status === 401) {
          setSession();
          return undefined;
        }
        if (!accessToken) setStatus('unavailable');
        throw error;
      }
    }).finally(() => { refreshPromise = undefined; });
  }
  return refreshPromise;
}

export async function apiFetch<T>(url: string, options: ApiRequestInit = {}): Promise<T> {
  const authenticated = url === '/api/me' || url.startsWith('/api/me/') || url.startsWith('/api/admin/')
    || url === '/api/auth/link-telegram';
  if (!authenticated) return request<T>(url, options);

  const previous = accessToken;
  try {
    return await request<T>(url, options, previous);
  } catch (error) {
    if (!(error instanceof ApiError) || error.status !== 401) throw error;
    options.signal?.throwIfAborted();
    const current = accessToken && accessToken !== previous ? accessToken : await restoreSession();
    if (!current) throw error;
    try {
      return await request<T>(url, options, current);
    } catch (retryError) {
      if (retryError instanceof ApiError && retryError.status === 401 && current === accessToken) setSession();
      throw retryError;
    }
  }
}
