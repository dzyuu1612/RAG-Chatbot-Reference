export type CustomerLeadStatus = 'NEW' | 'QUALIFIED' | 'CONTACTED' | 'CONVERTED' | 'ARCHIVED';

export type CustomerSourceChannel = 'WIDGET_CHAT' | 'CUSTOMER_EMBED' | 'EXTERNAL_API' | 'HUBCORE' | 'MANUAL';

export interface CustomerView {
  id: string;
  externalId?: string | null;
  fullName?: string | null;
  email?: string | null;
  phone?: string | null;
  company?: string | null;
  country?: string | null;
  leadStatus: CustomerLeadStatus;
  sourceChannel: CustomerSourceChannel;
  sourceBotId?: string | null;
  sourceSessionId?: string | null;
  sourceUrl?: string | null;
  interestsSummary?: string | null;
  tags: string[];
  customAttributes: Record<string, unknown>;
  notes?: string | null;
  messageCount: number;
  lastMessagePreview?: string | null;
  lastInteractionAt?: string | null;
  consentGiven?: boolean;
  consentAt?: string | null;
  consentSource?: string | null;
  retentionExpiresAt?: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface CustomerPiiAuditLogView {
  id: string;
  ownerId: string;
  actorUserId?: string | null;
  customerId?: string | null;
  action: string;
  channel: string;
  ipAddress?: string | null;
  detail?: string | null;
  createdAt: string;
}

export interface CustomerPurgeResponse {
  customerId: string;
  purged: boolean;
  purgedInteractions: number;
  auditLogId?: string | null;
  purgedAt: string;
}

export interface CustomerInteractionView {
  id: string;
  channel: string;
  sessionId?: string | null;
  role: string;
  content: string;
  extractedFields: Record<string, string>;
  createdAt: string;
}

export interface CustomerDetailView {
  customer: CustomerView;
  interactions: CustomerInteractionView[];
}

export interface CustomerPageView {
  items: CustomerView[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface CustomerStatsView {
  totalCustomers: number;
  fromWidgetChat: number;
  fromExternalSystems: number;
  fromWebsiteEmbed: number;
  qualifiedLeads: number;
  withVerifiedContact: number;
}

export interface UpsertCustomerRequest {
  externalId?: string;
  fullName?: string;
  email?: string;
  phone?: string;
  company?: string;
  country?: string;
  leadStatus?: CustomerLeadStatus;
  sourceChannel?: CustomerSourceChannel;
  sourceUrl?: string;
  interestsSummary?: string;
  tags?: string[];
  customAttributes?: Record<string, unknown>;
  notes?: string;
  consentGiven?: boolean;
  consentSource?: string;
  retentionExpiresAt?: string;
}

export interface CustomerIngestionKeyView {
  id: string;
  name: string;
  keyPrefix: string;
  embedPublicKey: string;
  allowedOrigins?: string | null;
  allowEmbedRead: boolean;
  active: boolean;
  lastUsedAt?: string | null;
  createdAt: string;
}

export interface CreateCustomerIngestionKeyRequest {
  name: string;
  allowedOrigins?: string;
  allowEmbedRead: boolean;
}

export interface CreateCustomerIngestionKeyResponse {
  key: CustomerIngestionKeyView;
  rawApiKey: string;
}

export interface CreateCustomerViewerTokenRequest {
  externalId: string;
  ttlSeconds?: number;
}

export interface CustomerViewerTokenResponse {
  embedPublicKey: string;
  externalId: string;
  viewerToken: string;
  expiresAt: string;
}

export interface CustomerListParams {
  q?: string;
  leadStatus?: string;
  sourceChannel?: string;
  page?: number;
  size?: number;
}

export const CUSTOMER_LEAD_STATUSES: readonly CustomerLeadStatus[] = [
  'NEW',
  'QUALIFIED',
  'CONTACTED',
  'CONVERTED',
  'ARCHIVED',
];

export const CUSTOMER_SOURCE_CHANNELS: readonly CustomerSourceChannel[] = [
  'WIDGET_CHAT',
  'CUSTOMER_EMBED',
  'EXTERNAL_API',
  'HUBCORE',
  'MANUAL',
];

export const LEAD_STATUS_META: Record<
  CustomerLeadStatus,
  { label: string; badgeVariant: 'default' | 'confirmed' | 'inferred' | 'proposal' | 'subtle' }
> = {
  NEW: { label: 'Mới ghi nhận', badgeVariant: 'default' },
  QUALIFIED: { label: 'Tiềm năng (Qualified)', badgeVariant: 'confirmed' },
  CONTACTED: { label: 'Đã liên hệ', badgeVariant: 'inferred' },
  CONVERTED: { label: 'Đã chuyển đổi', badgeVariant: 'proposal' },
  ARCHIVED: { label: 'Lưu trữ', badgeVariant: 'subtle' },
};

export const SOURCE_CHANNEL_META: Record<
  CustomerSourceChannel,
  { label: string; shortLabel: string; badgeVariant: 'default' | 'confirmed' | 'inferred' | 'proposal' | 'outline' }
> = {
  WIDGET_CHAT: { label: 'Chat AI Widget', shortLabel: 'WIDGET_CHAT', badgeVariant: 'default' },
  CUSTOMER_EMBED: { label: 'Web nhúng (Embed)', shortLabel: 'CUSTOMER_EMBED', badgeVariant: 'proposal' },
  EXTERNAL_API: { label: 'API Hệ thống ngoài', shortLabel: 'EXTERNAL_API', badgeVariant: 'inferred' },
  HUBCORE: { label: 'Đồng bộ HubCore', shortLabel: 'HUBCORE', badgeVariant: 'confirmed' },
  MANUAL: { label: 'Nhập thủ công', shortLabel: 'MANUAL', badgeVariant: 'outline' },
};

export interface CustomAttributeEntry {
  key: string;
  value: string;
}

export function parseTagsInput(raw: string): string[] {
  const seen = new Set<string>();
  const result: string[] = [];
  for (const part of raw.split(',')) {
    const trimmed = part.trim();
    if (!trimmed) continue;
    const normalized = trimmed.toLowerCase();
    if (!seen.has(normalized)) {
      seen.add(normalized);
      result.push(trimmed);
    }
  }
  return result;
}

export function customAttributesToEntries(attrs?: Record<string, unknown> | null): CustomAttributeEntry[] {
  if (!attrs || typeof attrs !== 'object') return [];
  return Object.entries(attrs).map(([key, val]) => ({
    key,
    value: val === null || val === undefined
      ? ''
      : typeof val === 'object'
        ? JSON.stringify(val)
        : String(val),
  }));
}

export function entriesToCustomAttributes(entries: CustomAttributeEntry[]): Record<string, unknown> {
  const result: Record<string, unknown> = {};
  for (const entry of entries) {
    const key = entry.key.trim();
    if (!key) continue;
    result[key] = entry.value.trim();
  }
  return result;
}

export function escapeHtmlAttr(value: string): string {
  return value
    .replace(/&/g, '&amp;')
    .replace(/"/g, '&quot;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;');
}

export function isSafeHttpUrl(url?: string | null): boolean {
  if (!url) return false;
  try {
    const parsed = new URL(url);
    return parsed.protocol === 'http:' || parsed.protocol === 'https:';
  } catch {
    return false;
  }
}

export interface EmbedSnippetOptions {
  baseUrl: string;
  embedPublicKey: string;
  mode: 'capture' | 'profile';
  primaryColor?: string;
  title?: string;
  externalId?: string;
  viewerToken?: string;
  requireConsent?: boolean;
}

export function buildCustomerEmbedSnippet(options: EmbedSnippetOptions): string {
  const cleanBase = (options.baseUrl.trim() || 'https://blueai.yourcompany.vn').replace(/\/+$/, '');
  const embedKey = escapeHtmlAttr(options.embedPublicKey.trim() || 'emb_public_key_demo');
  const color = escapeHtmlAttr((options.primaryColor || '#1e4fd8').trim());
  const titleAttr = options.title?.trim()
    ? `\n  data-title="${escapeHtmlAttr(options.title.trim())}"`
    : '';
  const shouldRequireConsent = options.requireConsent ?? true;
  const consentAttr = shouldRequireConsent ? '\n  data-require-consent="true"' : '';

  if (options.mode === 'profile') {
    const externalId = escapeHtmlAttr(options.externalId?.trim() || 'CUS-1001');
    const viewerToken = escapeHtmlAttr(options.viewerToken?.trim() || 'vtok1.SHORT_LIVED_VIEWER_TOKEN');
    return `<div id="blueai-customer-profile"></div>
<script
  src="${escapeHtmlAttr(cleanBase)}/customer-embed.js"
  data-embed-key="${embedKey}"
  data-mode="profile"
  data-external-id="${externalId}"
  data-viewer-token="${viewerToken}"
  data-target="#blueai-customer-profile"
  data-primary-color="${color}"${titleAttr}
  defer
></script>`;
  }

  return `<div id="blueai-customer-capture"></div>
<script
  src="${escapeHtmlAttr(cleanBase)}/customer-embed.js"
  data-embed-key="${embedKey}"
  data-mode="capture"
  data-target="#blueai-customer-capture"
  data-primary-color="${color}"${titleAttr}${consentAttr}
  defer
></script>`;
}

export function buildExternalCustomerApiExamples(baseUrl: string, apiKeyPlaceholder = 'YOUR_X_CUSTOMER_API_KEY') {
  const cleanBase = (baseUrl.trim() || 'https://blueai.yourcompany.vn').replace(/\/+$/, '');
  const key = apiKeyPlaceholder.trim() || 'YOUR_X_CUSTOMER_API_KEY';

  const upsertSingleCurl = `curl -X POST "${cleanBase}/api/v1/external/customers" \\
  -H "Content-Type: application/json" \\
  -H "X-Customer-Api-Key: ${key}" \\
  -d '{
    "externalId": "CRM-88421",
    "fullName": "Nguyễn Minh Châu",
    "email": "chau.nguyen@enterprise.vn",
    "phone": "+84901234567",
    "company": "Công ty Cổ phần Đại Dương Xanh",
    "country": "VN",
    "leadStatus": "QUALIFIED",
    "sourceUrl": "https://partner.enterprise.vn/checkout",
    "interestsSummary": "Quan tâm gói eSIM Doanh nghiệp Châu Á 50GB",
    "tags": ["b2b", "esim-asia", "vip"],
    "customAttributes": {
      "crmTier": "Gold",
      "employeeCount": 250
    }
  }'`;

  const upsertBatchCurl = `curl -X POST "${cleanBase}/api/v1/external/customers/batch" \\
  -H "Content-Type: application/json" \\
  -H "X-Customer-Api-Key: ${key}" \\
  -d '{
    "items": [
      {
        "externalId": "CRM-88421",
        "fullName": "Nguyễn Minh Châu",
        "email": "chau.nguyen@enterprise.vn",
        "phone": "+84901234567",
        "company": "Đại Dương Xanh",
        "leadStatus": "QUALIFIED"
      },
      {
        "externalId": "CRM-88422",
        "fullName": "Trần Quốc Bảo",
        "email": "bao.tran@globaltrade.vn",
        "phone": "+84987654321",
        "company": "Global Trade VN",
        "leadStatus": "NEW"
      }
    ]
  }'`;

  const getByExternalIdCurl = `curl -X GET "${cleanBase}/api/v1/external/customers/CRM-88421" \\
  -H "Accept: application/json" \\
  -H "X-Customer-Api-Key: ${key}"`;

  const mintViewerTokenCurl = `curl -X POST "${cleanBase}/api/v1/external/customers/CRM-88421/viewer-token" \\
  -H "Content-Type: application/json" \\
  -H "X-Customer-Api-Key: ${key}" \\
  -d '{
    "ttlSeconds": 300
  }'`;

  return {
    upsertSingleCurl,
    upsertBatchCurl,
    getByExternalIdCurl,
    mintViewerTokenCurl,
  };
}
