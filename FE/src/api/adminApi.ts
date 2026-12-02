import type {
  AiTokenQuota,
  ChatQuota,
  GeminiUsageFilter,
  GeminiUsageRangeReport,
  QuotaOverview,
  SystemMetricsResponse,
  TemporaryPassword,
  UserResponse,
} from './apiTypes';
import type { BlueAiHttpClient } from './httpClient';

export function createAdminApi(client: BlueAiHttpClient) {
  return {
    async getChatQuota(): Promise<ChatQuota> {
      return client.authorizedRequest<ChatQuota>('/api/v1/auth/quota', { method: 'GET' });
    },

    async getAiTokenQuota(): Promise<AiTokenQuota> {
      return client.authorizedRequest<AiTokenQuota>('/api/v1/auth/ai-quota', { method: 'GET' });
    },

    async getQuotaOverview(): Promise<QuotaOverview> {
      return client.authorizedRequest<QuotaOverview>('/api/v1/admin/quotas', { method: 'GET' });
    },

    async getSystemMetrics(): Promise<SystemMetricsResponse> {
      return client.authorizedRequest<SystemMetricsResponse>('/api/v1/system/metrics', { method: 'GET' });
    },

    async getGeminiUsage(filters: GeminiUsageFilter): Promise<GeminiUsageRangeReport> {
      const params = new URLSearchParams({
        startDate: filters.startDate,
        endDate: filters.endDate,
        page: String(filters.page),
        pageSize: String(filters.pageSize),
      });
      return client.authorizedRequest<GeminiUsageRangeReport>(`/api/v1/system/gemini-usage?${params}`, { method: 'GET' });
    },

    async listManagedUsers(): Promise<UserResponse[]> {
      return client.authorizedRequest<UserResponse[]>('/api/v1/admin/users', { method: 'GET' });
    },

    async createManagedUser(details: {
      email: string;
      password: string;
      fullName: string;
      role: 'ADMIN' | 'USER';
    }): Promise<UserResponse> {
      return client.authorizedRequest<UserResponse>('/api/v1/admin/users', {
        method: 'POST',
        body: JSON.stringify(details),
      });
    },

    async updateManagedUserStatus(userId: string, status: 'ACTIVE' | 'DISABLED'): Promise<UserResponse> {
      return client.authorizedRequest<UserResponse>(`/api/v1/admin/users/${encodeURIComponent(userId)}/status`, {
        method: 'PATCH',
        body: JSON.stringify({ status }),
      });
    },

    async resetManagedUserPassword(userId: string, currentPassword: string): Promise<TemporaryPassword> {
      return client.authorizedRequest<TemporaryPassword>(`/api/v1/admin/users/${encodeURIComponent(userId)}/password`, {
        method: 'POST',
        body: JSON.stringify({ currentPassword }),
      });
    },

    async deleteManagedUser(userId: string): Promise<UserResponse> {
      return client.authorizedRequest<UserResponse>(`/api/v1/admin/users/${encodeURIComponent(userId)}`, { method: 'DELETE' });
    },
  };
}
