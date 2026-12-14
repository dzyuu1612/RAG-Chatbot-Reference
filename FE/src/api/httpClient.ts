import type { AuthResponse } from './apiTypes';

const DEFAULT_API_BASE_URL = '';
const TOKEN_STORAGE_KEY = 'blueai.accessToken';
const REFRESH_TOKEN_STORAGE_KEY = 'blueai.refreshToken';

type FetchImplementation = typeof fetch;

interface ApiErrorBody {
  code?: string;
  message?: string;
  retryAfterSeconds?: number;
  error?: {
    code?: string;
    message?: string;
    retryAfterSeconds?: number;
  };
}

export interface BlueAiApiOptions {
  baseUrl?: string;
  accessToken?: string;
  refreshToken?: string;
  sessionMode?: 'browser' | 'token';
  fetchImpl?: FetchImplementation;
}

export class BlueAiApiError extends Error {
  constructor(
    message: string,
    public readonly status: number,
    public readonly code: string,
    public readonly retryAfterSeconds?: number,
    public readonly contentLanguage?: string,
  ) {
    super(message);
    this.name = 'BlueAiApiError';
  }
}

function withoutTrailingSlash(value: string): string {
  return value.replace(/\/+$/, '');
}

function removeStoredTokens(): void {
  if (typeof window !== 'undefined') {
    try {
      // Migrate by discarding old JS-readable credentials, never importing them.
      window.localStorage.removeItem(TOKEN_STORAGE_KEY);
      window.localStorage.removeItem(REFRESH_TOKEN_STORAGE_KEY);
    } catch { /* Storage may be disabled by the browser's privacy policy. */ }
  }
}

async function readApiError(response: Response): Promise<BlueAiApiError> {
  let body: ApiErrorBody | undefined;
  try {
    body = await response.json() as ApiErrorBody;
  } catch {
    // Preserve the HTTP status when an upstream proxy returns a non-JSON body.
  }

  const code = body?.code || body?.error?.code || `HTTP_${response.status}`;
  const message = body?.message || body?.error?.message || 'BlueAI API returned an unexpected error.';
  const retryHeader = response.headers.get('Retry-After');
  const numericRetry = retryHeader === null ? NaN : Number(retryHeader);
  const headerRetryAfter = Number.isFinite(numericRetry) ? numericRetry
    : retryHeader ? Math.ceil((Date.parse(retryHeader) - Date.now()) / 1000) : NaN;
  const bodyRetry = body?.retryAfterSeconds ?? body?.error?.retryAfterSeconds;
  const retryAfter = Number.isFinite(headerRetryAfter)
    ? headerRetryAfter
    : typeof bodyRetry === 'number' && Number.isFinite(bodyRetry)
      ? bodyRetry
      : NaN;
  return new BlueAiApiError(message, response.status, code,
    Number.isFinite(retryAfter) ? Math.max(1, retryAfter) : undefined,
    response.headers.get('Content-Language') || undefined);
}

/**
 * Shared HTTP transport and session/token lifecycle coordinator for BlueAI API modules.
 */
export class BlueAiHttpClient {
  private readonly baseUrl: string;
  private readonly fetchImpl: FetchImplementation;
  private accessToken?: string;
  private refreshToken?: string;
  private refreshing?: Promise<string>;
  private readonly browserSession: boolean;
  private browserSessionAvailable = true;
  private sessionVersion = 0;
  private readonly sessionClearedListeners = new Set<() => void>();
  private readonly quotaChangedListeners = new Set<(retryAfterSeconds?: number) => void>();

  constructor(options: BlueAiApiOptions = {}) {
    this.baseUrl = withoutTrailingSlash(options.baseUrl ?? DEFAULT_API_BASE_URL);
    this.fetchImpl = options.fetchImpl || globalThis.fetch.bind(globalThis);
    this.browserSession = (options.sessionMode ?? (options.accessToken || options.refreshToken ? 'token' : 'browser')) === 'browser';
    this.accessToken = options.accessToken;
    this.refreshToken = this.browserSession ? undefined : options.refreshToken;
    removeStoredTokens();
  }

  hasSession(): boolean {
    return Boolean(this.accessToken || this.refreshToken || (this.browserSession && this.browserSessionAvailable));
  }

  onSessionCleared(listener: () => void): () => void {
    this.sessionClearedListeners.add(listener);
    return () => { this.sessionClearedListeners.delete(listener); };
  }

  onQuotaChanged(listener: (retryAfterSeconds?: number) => void): () => void {
    this.quotaChangedListeners.add(listener);
    return () => { this.quotaChangedListeners.delete(listener); };
  }

  clearSession(): void {
    const hadAuthenticatedSession = Boolean(this.accessToken || this.refreshToken);
    this.sessionVersion++;
    this.accessToken = undefined;
    this.refreshToken = undefined;
    this.refreshing = undefined;
    this.browserSessionAvailable = false;
    removeStoredTokens();
    if (hadAuthenticatedSession) this.sessionClearedListeners.forEach(listener => listener());
  }

  authPath(action: 'login' | 'refresh' | 'logout' | 'password/change'): string {
    return `/api/v1/auth/${this.browserSession ? 'browser/' : ''}${action}`;
  }

  applyAuthResponse(response: AuthResponse): void {
    this.accessToken = response.accessToken;
    this.refreshToken = this.browserSession ? undefined : response.refreshToken;
    this.browserSessionAvailable = true;
  }

  async waitForPendingRefresh(): Promise<void> {
    // Finish a single-flight rotation before revoking the latest credential.
    await this.refreshing?.catch(() => undefined);
  }

  hasLogoutTarget(): boolean {
    return Boolean(this.browserSession || this.refreshToken);
  }

  getLogoutBody(): string | undefined {
    return this.browserSession ? undefined : JSON.stringify({ refreshToken: this.refreshToken });
  }

  async authorizedRequest<T>(path: string, init: RequestInit): Promise<T> {
    const token = await this.ensureAccessToken();
    try {
      return await this.request<T>(path, init, token);
    } catch (error) {
      if (!(error instanceof BlueAiApiError) || error.status !== 401 || !this.hasRefreshCredential()) {
        if (error instanceof BlueAiApiError && error.status === 401) this.clearSession();
        throw error;
      }

      const refreshedToken = await this.refreshAccessToken();
      try {
        return await this.request<T>(path, init, refreshedToken);
      } catch (retryError) {
        if (retryError instanceof BlueAiApiError && retryError.status === 401) this.clearSession();
        throw retryError;
      }
    }
  }

  async request<T>(path: string, init: RequestInit, token?: string): Promise<T> {
    const headers = new Headers(init.headers);
    if (!(init.body instanceof FormData)) {
      headers.set('Content-Type', 'application/json');
    }
    if (token) headers.set('Authorization', `Bearer ${token}`);
    const cookieAuth = this.browserSession && path.startsWith('/api/v1/auth/browser/');
    if (cookieAuth) headers.set('X-BlueAI-Browser', '1');

    const send = () => this.fetchImpl(`${this.baseUrl}${path}`, {
      ...init,
      headers,
      credentials: cookieAuth ? 'include' : 'omit',
    });
    // Serialize cookie rotation across tabs so both cannot consume the same refresh token.
    const response = cookieAuth && typeof navigator !== 'undefined' && navigator.locks
      ? await navigator.locks.request('blueai-browser-session', send)
      : await send();
    const chatRequest = init.method === 'POST' && /\/(ask|preview)$/.test(path);
    if (!response.ok) {
      const error = await readApiError(response);
      // Avoid re-triggering quota polling when the quota endpoint itself returns 429.
      const isQuotaPoll = /\/auth\/(quota|ai-quota)(\?|$)/.test(path);
      if (error.status === 429 && !isQuotaPoll) {
        const retryAfterSeconds = error.retryAfterSeconds ?? 15;
        this.quotaChangedListeners.forEach(listener => listener(retryAfterSeconds));
      } else if (chatRequest) {
        this.quotaChangedListeners.forEach(listener => listener());
      }
      throw error;
    }
    if (chatRequest) this.quotaChangedListeners.forEach(listener => listener());
    if (response.status === 204) return undefined as T;
    return response.json() as Promise<T>;
  }

  private async ensureAccessToken(): Promise<string> {
    if (this.accessToken) return this.accessToken;
    if (this.hasRefreshCredential()) return this.refreshAccessToken();
    throw new BlueAiApiError('Vui lòng đăng nhập để tiếp tục.', 401, 'AUTH_REQUIRED');
  }

  private async refreshAccessToken(): Promise<string> {
    if (this.refreshing) return this.refreshing;
    const refreshToken = this.refreshToken;
    if (!this.hasRefreshCredential()) {
      throw new BlueAiApiError('Phiên đăng nhập đã hết hạn.', 401, 'AUTH_REQUIRED');
    }

    const version = this.sessionVersion;
    const pending = this.request<AuthResponse>(this.authPath('refresh'), {
      method: 'POST',
      body: this.browserSession ? undefined : JSON.stringify({ refreshToken }),
    }).then((response) => {
      if (version !== this.sessionVersion) throw new BlueAiApiError('Phiên đăng nhập đã thay đổi.', 401, 'AUTH_REQUIRED');
      this.applyAuthResponse(response);
      return response.accessToken;
    }).catch((error) => {
      if (version === this.sessionVersion) this.clearSession();
      throw error;
    }).finally(() => {
      if (this.refreshing === pending) this.refreshing = undefined;
    });
    this.refreshing = pending;
    return this.refreshing;
  }

  private hasRefreshCredential(): boolean {
    return Boolean(this.refreshToken || (this.browserSession && this.browserSessionAvailable));
  }
}
