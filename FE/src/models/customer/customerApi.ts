import { blueAiApi } from '../api/blueAiApi';
import { BlueAiHttpClient } from '../api/httpClient';
import type {
  CreateCustomerIngestionKeyRequest,
  CreateCustomerIngestionKeyResponse,
  CreateCustomerViewerTokenRequest,
  CustomerDetailView,
  CustomerIngestionKeyView,
  CustomerInteractionView,
  CustomerListParams,
  CustomerPageView,
  CustomerPiiAuditLogView,
  CustomerPurgeResponse,
  CustomerStatsView,
  CustomerView,
  CustomerViewerTokenResponse,
  UpsertCustomerRequest,
} from './customerTypes';

function normalizeCustomer(raw: CustomerView): CustomerView {
  return {
    ...raw,
    tags: Array.isArray(raw.tags) ? raw.tags : [],
    customAttributes: raw.customAttributes && typeof raw.customAttributes === 'object' ? raw.customAttributes : {},
    messageCount: typeof raw.messageCount === 'number' ? raw.messageCount : 0,
    consentGiven: Boolean(raw.consentGiven),
  };
}

function normalizeInteraction(raw: CustomerInteractionView): CustomerInteractionView {
  return {
    ...raw,
    extractedFields: raw.extractedFields && typeof raw.extractedFields === 'object' ? raw.extractedFields : {},
  };
}

export function createCustomerApi(
  client: BlueAiHttpClient = (blueAiApi as unknown as { client: BlueAiHttpClient }).client,
) {
  return {
    async listCustomers(params: CustomerListParams = {}): Promise<CustomerPageView> {
      const search = new URLSearchParams();
      if (params.q && params.q.trim()) search.set('q', params.q.trim());
      if (params.leadStatus && params.leadStatus.trim()) search.set('leadStatus', params.leadStatus.trim());
      if (params.sourceChannel && params.sourceChannel.trim()) search.set('sourceChannel', params.sourceChannel.trim());
      if (params.page !== undefined) search.set('page', String(params.page));
      if (params.size !== undefined) search.set('size', String(params.size));

      const queryString = search.toString();
      const path = queryString ? `/api/v1/customers?${queryString}` : '/api/v1/customers';
      const page = await client.authorizedRequest<CustomerPageView>(path, { method: 'GET' });
      return {
        ...page,
        items: Array.isArray(page.items) ? page.items.map(normalizeCustomer) : [],
      };
    },

    async getCustomerStats(): Promise<CustomerStatsView> {
      return client.authorizedRequest<CustomerStatsView>('/api/v1/customers/stats', { method: 'GET' });
    },

    async getCustomerDetail(id: string): Promise<CustomerDetailView> {
      const detail = await client.authorizedRequest<CustomerDetailView>(
        `/api/v1/customers/${encodeURIComponent(id)}`,
        { method: 'GET' },
      );
      return {
        customer: normalizeCustomer(detail.customer),
        interactions: Array.isArray(detail.interactions) ? detail.interactions.map(normalizeInteraction) : [],
      };
    },

    async createCustomer(payload: UpsertCustomerRequest): Promise<CustomerView> {
      const created = await client.authorizedRequest<CustomerView>('/api/v1/customers', {
        method: 'POST',
        body: JSON.stringify(payload),
      });
      return normalizeCustomer(created);
    },

    async updateCustomer(id: string, payload: UpsertCustomerRequest): Promise<CustomerView> {
      const updated = await client.authorizedRequest<CustomerView>(
        `/api/v1/customers/${encodeURIComponent(id)}`,
        {
          method: 'PUT',
          body: JSON.stringify(payload),
        },
      );
      return normalizeCustomer(updated);
    },

    async deleteCustomer(id: string): Promise<void> {
      await client.authorizedRequest<void>(`/api/v1/customers/${encodeURIComponent(id)}`, {
        method: 'DELETE',
      });
    },

    async purgeCustomer(id: string): Promise<CustomerPurgeResponse> {
      return client.authorizedRequest<CustomerPurgeResponse>(
        `/api/v1/customers/${encodeURIComponent(id)}/purge`,
        {
          method: 'DELETE',
        },
      );
    },

    async getCustomerPiiAudit(id: string, limit = 50): Promise<CustomerPiiAuditLogView[]> {
      const logs = await client.authorizedRequest<CustomerPiiAuditLogView[]>(
        `/api/v1/customers/${encodeURIComponent(id)}/pii-audit?limit=${encodeURIComponent(String(limit))}`,
        { method: 'GET' },
      );
      return Array.isArray(logs) ? logs : [];
    },

    async listWorkspacePiiAudit(limit = 50): Promise<CustomerPiiAuditLogView[]> {
      const logs = await client.authorizedRequest<CustomerPiiAuditLogView[]>(
        `/api/v1/customers/pii-audit?limit=${encodeURIComponent(String(limit))}`,
        { method: 'GET' },
      );
      return Array.isArray(logs) ? logs : [];
    },

    async listIngestionKeys(): Promise<CustomerIngestionKeyView[]> {
      const keys = await client.authorizedRequest<CustomerIngestionKeyView[]>('/api/v1/customers/keys', {
        method: 'GET',
      });
      return Array.isArray(keys) ? keys : [];
    },

    async createIngestionKey(payload: CreateCustomerIngestionKeyRequest): Promise<CreateCustomerIngestionKeyResponse> {
      return client.authorizedRequest<CreateCustomerIngestionKeyResponse>('/api/v1/customers/keys', {
        method: 'POST',
        body: JSON.stringify(payload),
      });
    },

    async deleteIngestionKey(id: string): Promise<void> {
      await client.authorizedRequest<void>(`/api/v1/customers/keys/${encodeURIComponent(id)}`, {
        method: 'DELETE',
      });
    },

    async createViewerToken(
      keyId: string,
      payload: CreateCustomerViewerTokenRequest,
    ): Promise<CustomerViewerTokenResponse> {
      return client.authorizedRequest<CustomerViewerTokenResponse>(
        `/api/v1/customers/keys/${encodeURIComponent(keyId)}/viewer-token`,
        {
          method: 'POST',
          body: JSON.stringify(payload),
        },
      );
    },
  };
}

export type CustomerApi = ReturnType<typeof createCustomerApi>;

export const customerApi = createCustomerApi();
