import {
  DEFAULT_HUBCORE_ENDPOINT_PATH,
  HUBCORE_AUTH_HEADER_OPTIONS,
  HUBCORE_SCOPE_OPTIONS,
  type HubCoreAuthHeader,
  type HubCoreScope,
} from '../types/hubCoreTypes';

export const HUBCORE_MIN_RECORDS = 1;
export const HUBCORE_MAX_RECORDS = 100;
export const HUBCORE_MIN_TIMEOUT_MS = 500;
export const HUBCORE_MAX_TIMEOUT_MS = 15000;

export interface HubCoreUrlValidationOptions {
  allowLocalHttp?: boolean;
}

export interface HubCoreUrlValidationResult {
  valid: boolean;
  normalizedUrl: string;
  error?: string;
}

const VALID_SCOPES = new Set<string>(HUBCORE_SCOPE_OPTIONS.map(option => option.value));
const VALID_AUTH_HEADERS = new Set<string>(HUBCORE_AUTH_HEADER_OPTIONS.map(option => option.value));

function isLocalDevHostname(hostname: string): boolean {
  const normalized = hostname.toLowerCase();
  return normalized === 'localhost' || normalized === '127.0.0.1';
}

function defaultAllowLocalHttp(): boolean {
  const metaEnv = (import.meta as ImportMeta & { env?: { PROD?: boolean } }).env;
  return !metaEnv?.PROD;
}

/**
 * Validates and normalizes a HubCore Base URL.
 * Must be a valid `https://` URL (or `http://localhost` / `http://127.0.0.1` in dev),
 * with no embedded credentials (`username`/`password`), query string, or hash fragment.
 */
export function validateHubCoreUrl(
  rawUrl: string,
  options: HubCoreUrlValidationOptions = {},
): HubCoreUrlValidationResult {
  const trimmed = rawUrl.trim();
  if (!trimmed) {
    return {
      valid: false,
      normalizedUrl: '',
      error: 'Vui lòng nhập HubCore Base URL.',
    };
  }

  let parsed: URL;
  try {
    parsed = new URL(trimmed);
  } catch {
    return {
      valid: false,
      normalizedUrl: trimmed,
      error: 'HubCore Base URL không đúng định dạng URL hợp lệ.',
    };
  }

  if (parsed.username !== '' || parsed.password !== '') {
    return {
      valid: false,
      normalizedUrl: '',
      error: 'HubCore Base URL không được chứa thông tin đăng nhập (username/password) trong URL.',
    };
  }

  const allowLocalHttp = options.allowLocalHttp ?? defaultAllowLocalHttp();
  const isHttps = parsed.protocol === 'https:';
  const isAllowedLocalHttp = parsed.protocol === 'http:' && allowLocalHttp && isLocalDevHostname(parsed.hostname);

  if (!isHttps && !isAllowedLocalHttp) {
    if (parsed.protocol === 'http:' && isLocalDevHostname(parsed.hostname)) {
      return {
        valid: false,
        normalizedUrl: '',
        error: 'Môi trường production yêu cầu HubCore Base URL sử dụng giao thức https://.',
      };
    }
    return {
      valid: false,
      normalizedUrl: '',
      error: 'HubCore Base URL phải bắt đầu bằng https:// (hoặc http://localhost, http://127.0.0.1 khi phát triển cục bộ).',
    };
  }

  if (!parsed.hostname) {
    return {
      valid: false,
      normalizedUrl: '',
      error: 'HubCore Base URL thiếu tên miền máy chủ.',
    };
  }

  if (parsed.search || parsed.hash) {
    return {
      valid: false,
      normalizedUrl: '',
      error: 'HubCore Base URL không được chứa tham số truy vấn (?) hoặc neo (#). Hãy cấu hình đường dẫn ở mục Endpoint.',
    };
  }

  const cleanPath = parsed.pathname === '/' ? '' : parsed.pathname.replace(/\/+$/, '');
  return {
    valid: true,
    normalizedUrl: `${parsed.origin}${cleanPath}`,
  };
}

/**
 * Normalizes a HubCore endpoint path (defaults to `/api/v1/context` when blank).
 */
export function normalizeEndpointPath(rawPath: string): string {
  const trimmed = rawPath.trim();
  if (!trimmed) return DEFAULT_HUBCORE_ENDPOINT_PATH;
  return trimmed.startsWith('/') ? trimmed : `/${trimmed}`;
}

/**
 * Validates that an endpoint path is relative, starts with `/`, and has no traversal or scheme injection.
 */
export function validateEndpointPath(rawPath: string): { valid: boolean; normalizedPath: string; error?: string } {
  const normalized = normalizeEndpointPath(rawPath);
  if (normalized.includes('://') || normalized.startsWith('//')) {
    return {
      valid: false,
      normalizedPath: normalized,
      error: 'Endpoint lấy dữ liệu chỉ được phép là đường dẫn tương đối (ví dụ: /api/v1/context).',
    };
  }
  if (normalized.includes('..') || /\s/.test(normalized)) {
    return {
      valid: false,
      normalizedPath: normalized,
      error: 'Endpoint lấy dữ liệu không được chứa khoảng trắng hoặc ký tự chuyển thư mục (..).',
    };
  }
  return { valid: true, normalizedPath: normalized };
}

/**
 * Parses and normalizes a comma/newline/semicolon-separated list of field names,
 * trimming whitespace, dropping blanks, and deduplicating while preserving first-seen order.
 */
export function parseFieldList(rawInput: string): string[] {
  if (!rawInput) return [];
  const seen = new Set<string>();
  const result: string[] = [];
  for (const part of rawInput.split(/[,\n;]+/)) {
    const cleaned = part.trim();
    if (!cleaned || seen.has(cleaned)) continue;
    seen.add(cleaned);
    result.push(cleaned);
  }
  return result;
}

/**
 * Formats an array of field names into a clean comma-separated string for form editing.
 */
export function formatFieldList(fields: readonly string[] | undefined | null): string {
  if (!fields || fields.length === 0) return '';
  return parseFieldList(fields.join(', ')).join(', ');
}

/**
 * Normalizes and filters `allowedScopes` to known `HubCoreScope` values without duplicates.
 */
export function normalizeAllowedScopes(scopes: readonly string[]): HubCoreScope[] {
  const seen = new Set<HubCoreScope>();
  const output: HubCoreScope[] = [];
  for (const raw of scopes) {
    const trimmed = raw.trim() as HubCoreScope;
    if (VALID_SCOPES.has(trimmed) && !seen.has(trimmed)) {
      seen.add(trimmed);
      output.push(trimmed);
    }
  }
  return output;
}

export function isValidAuthHeader(value: string): value is HubCoreAuthHeader {
  return VALID_AUTH_HEADERS.has(value);
}

export function validateMaxRecords(value: number): boolean {
  return Number.isInteger(value) && value >= HUBCORE_MIN_RECORDS && value <= HUBCORE_MAX_RECORDS;
}

export function validateTimeoutMs(value: number): boolean {
  return Number.isInteger(value) && value >= HUBCORE_MIN_TIMEOUT_MS && value <= HUBCORE_MAX_TIMEOUT_MS;
}

export function formatMaskedKeyHint(apiKeyHint?: string | null): string {
  const trimmed = apiKeyHint?.trim();
  if (!trimmed) return '••••••••';
  if (trimmed.includes('•') || trimmed.includes('*')) return trimmed;
  return `••••${trimmed}`;
}

export interface HubCoreValidationDraftInput {
  enabled: boolean;
  hubCoreUrl: string;
  endpointPath: string;
  maxRecords: number;
  timeoutMs: number;
  requireUrl?: boolean;
  urlOptions?: HubCoreUrlValidationOptions;
}

export interface HubCoreValidationErrors {
  hubCoreUrl?: string;
  endpointPath?: string;
  maxRecords?: string;
  timeoutMs?: string;
}

export function validateHubCoreDraft(input: HubCoreValidationDraftInput): HubCoreValidationErrors {
  const errors: HubCoreValidationErrors = {};
  const shouldValidateUrl = input.enabled || input.requireUrl || input.hubCoreUrl.trim().length > 0;

  if (shouldValidateUrl) {
    const urlCheck = validateHubCoreUrl(input.hubCoreUrl, input.urlOptions);
    if (!urlCheck.valid) {
      errors.hubCoreUrl = urlCheck.error;
    }
  }

  const endpointCheck = validateEndpointPath(input.endpointPath);
  if (!endpointCheck.valid) {
    errors.endpointPath = endpointCheck.error;
  }

  if (!validateMaxRecords(input.maxRecords)) {
    errors.maxRecords = `Số bản ghi tối đa phải là số nguyên từ ${HUBCORE_MIN_RECORDS} đến ${HUBCORE_MAX_RECORDS}.`;
  }

  if (!validateTimeoutMs(input.timeoutMs)) {
    errors.timeoutMs = `Thời gian chờ (timeout) phải là số nguyên từ ${HUBCORE_MIN_TIMEOUT_MS} đến ${HUBCORE_MAX_TIMEOUT_MS} ms.`;
  }

  return errors;
}
