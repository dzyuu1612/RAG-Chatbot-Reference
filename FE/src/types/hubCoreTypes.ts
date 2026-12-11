export type HubCoreScope =
  | 'products'
  | 'pricing'
  | 'inventory'
  | 'orders'
  | 'policies'
  | 'customer_tier'
  | 'faq';

export type HubCoreAuthHeader = 'X-Api-Key' | 'Authorization' | 'apiKey';

export interface HubCoreConfigView {
  botId: string;
  enabled: boolean;
  hubCoreUrl: string;
  apiKeyConfigured: boolean;
  apiKeyHint?: string | null;
  authHeaderName: HubCoreAuthHeader;
  endpointPath: string;
  allowedScopes: string[];
  allowedFields: string[];
  blockedFields: string[];
  maxRecords: number;
  timeoutMs: number;
  updatedAt?: string | null;
}

export interface UpdateHubCoreConfigRequest {
  enabled: boolean;
  hubCoreUrl: string;
  apiKey?: string;
  clearApiKey?: boolean;
  authHeaderName: HubCoreAuthHeader;
  endpointPath: string;
  allowedScopes: string[];
  allowedFields: string[];
  blockedFields: string[];
  maxRecords: number;
  timeoutMs: number;
}

export type HubCoreTestPreviewRequest = Partial<UpdateHubCoreConfigRequest> & {
  sampleQuery?: string;
};

export interface HubCoreTestPreviewResponse {
  reachable: boolean;
  statusCode: number;
  latencyMs: number;
  totalRawRecords: number;
  returnedRecords: number;
  strippedFields: string[];
  filteredDataPreview: Record<string, unknown>[];
  message: string;
}

export interface HubCoreScopeOption {
  value: HubCoreScope;
  label: string;
  description: string;
}

export const HUBCORE_SCOPE_OPTIONS: readonly HubCoreScopeOption[] = [
  { value: 'products', label: 'Sản phẩm (products)', description: 'Danh mục gói cước, sản phẩm và thông số kỹ thuật công khai' },
  { value: 'pricing', label: 'Giá bán (pricing)', description: 'Giá niêm yết, khuyến mãi công khai cho khách hàng' },
  { value: 'inventory', label: 'Tồn kho (inventory)', description: 'Trạng thái còn hàng và khả năng cung ứng' },
  { value: 'orders', label: 'Đơn hàng (orders)', description: 'Trạng thái xử lý và giao vận đơn hàng theo ngữ cảnh phiên' },
  { value: 'policies', label: 'Chính sách (policies)', description: 'Bảo hành, đổi trả, điều khoản dịch vụ' },
  { value: 'customer_tier', label: 'Hạng khách hàng (customer_tier)', description: 'Phân hạng thành viên và quyền lợi ưu đãi' },
  { value: 'faq', label: 'Hỏi đáp (faq)', description: 'Câu hỏi thường gặp đã kiểm duyệt trên HubCore' },
] as const;

export const HUBCORE_AUTH_HEADER_OPTIONS: readonly { value: HubCoreAuthHeader; label: string }[] = [
  { value: 'X-Api-Key', label: 'X-Api-Key (Header khoá chuẩn)' },
  { value: 'Authorization', label: 'Authorization (Bearer Token)' },
  { value: 'apiKey', label: 'apiKey (Header tuỳ chỉnh)' },
] as const;

export const DEFAULT_HUBCORE_ENDPOINT_PATH = '/api/v1/context';
export const DEFAULT_HUBCORE_AUTH_HEADER: HubCoreAuthHeader = 'X-Api-Key';
export const DEFAULT_HUBCORE_SCOPES: HubCoreScope[] = ['products', 'pricing', 'faq'];
export const DEFAULT_HUBCORE_BLOCKED_FIELDS: string[] = [
  'costPrice',
  'internalMargin',
  'apiKey',
  'secret',
  'password',
];
export const DEFAULT_HUBCORE_MAX_RECORDS = 10;
export const DEFAULT_HUBCORE_TIMEOUT_MS = 5000;
