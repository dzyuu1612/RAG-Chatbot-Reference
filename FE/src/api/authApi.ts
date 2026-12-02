import type { AuthResponse, LoginCredentials, UserResponse } from './apiTypes';
import type { BlueAiHttpClient } from './httpClient';

export function createAuthApi(client: BlueAiHttpClient) {
  return {
    async changeMyPassword(newPassword: string, currentPassword?: string): Promise<void> {
      return client.authorizedRequest<void>(client.authPath('password/change'), {
        method: 'POST',
        body: JSON.stringify({ currentPassword, newPassword }),
      });
    },

    async login(credentials: LoginCredentials): Promise<UserResponse> {
      const response = await client.request<AuthResponse>(client.authPath('login'), {
        method: 'POST',
        body: JSON.stringify(credentials),
      });
      client.applyAuthResponse(response);
      return response.user;
    },

    async getCurrentUser(): Promise<UserResponse> {
      return client.authorizedRequest<UserResponse>('/api/v1/auth/me', { method: 'GET' });
    },

    async logout(): Promise<void> {
      try {
        await client.waitForPendingRefresh();
        if (client.hasLogoutTarget()) {
          await client.request<void>(client.authPath('logout'), {
            method: 'POST',
            body: client.getLogoutBody(),
          });
        }
      } finally {
        client.clearSession();
      }
    },
  };
}
