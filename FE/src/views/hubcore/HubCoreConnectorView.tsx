import React from 'react';
import {
  AlertTriangle,
  Braces,
  CheckCircle2,
  Database,
  Eye,
  EyeOff,
  FlaskConical,
  KeyRound,
  LoaderCircle,
  RotateCcw,
  Save,
  Shield,
  Table,
  Trash2,
} from 'lucide-react';
import { useHubCoreController } from '../../controllers/hubcore/useHubCoreController';
import type { HubCoreApi } from '../../models/hubcore/hubCoreApi';
import {
  DEFAULT_HUBCORE_BLOCKED_FIELDS,
  HUBCORE_AUTH_HEADER_OPTIONS,
  HUBCORE_SCOPE_OPTIONS,
  type HubCoreAuthHeader,
  type HubCoreConfigView,
} from '../../models/hubcore/hubCoreTypes';
import {
  formatMaskedKeyHint,
  HUBCORE_MAX_RECORDS,
  HUBCORE_MAX_TIMEOUT_MS,
  HUBCORE_MIN_RECORDS,
  HUBCORE_MIN_TIMEOUT_MS,
} from '../../models/hubcore/hubCoreValidation';
import { inputClass, labelClass } from '../studio/StudioPrimitives';

export interface HubCoreConnectorViewProps {
  botId: string;
  botName?: string;
  isPublished?: boolean;
  api?: HubCoreApi;
  onSaved?: (config: HubCoreConfigView) => void;
}

function formatCellValue(value: unknown): string {
  if (value === null || value === undefined) return '—';
  if (typeof value === 'object') {
    try {
      return JSON.stringify(value);
    } catch {
      return String(value);
    }
  }
  return String(value);
}

/**
 * Studio MVC View for configuring HubCore URL, encrypted API Key, auth header,
 * endpoint path, data governance rules, and live filtered data preview.
 */
export const HubCoreConnectorView: React.FC<HubCoreConnectorViewProps> = ({
  botId,
  botName,
  isPublished = false,
  api,
  onSaved,
}) => {
  const controller = useHubCoreController(botId, { api, onSaved });
  const {
    savedConfig,
    draft,
    isLoading,
    isSaving,
    isTesting,
    isDirty,
    loadError,
    saveError,
    saveSuccessMessage,
    previewError,
    previewResult,
    validationErrors,
  } = controller;

  const [showDraftApiKey, setShowDraftApiKey] = React.useState(false);
  const [previewMode, setPreviewMode] = React.useState<'table' | 'json'>('table');

  const tryAutoSplitFullHubCoreUrl = React.useCallback(
    (rawValue: string, splitWithoutQuery: boolean): boolean => {
      const currentEndpoint = draft.endpointPath.trim();
      const isDefaultEndpoint =
        !currentEndpoint || currentEndpoint === '/' || currentEndpoint === '/api/v1/context';
      if (!isDefaultEndpoint) return false;

      const trimmed = rawValue.trim();
      if (!trimmed || (!splitWithoutQuery && !trimmed.includes('?'))) return false;
      try {
        const parsed = new URL(trimmed);
        if (
          (parsed.protocol !== 'https:' && parsed.protocol !== 'http:') ||
          !parsed.hostname ||
          parsed.username !== '' ||
          parsed.password !== '' ||
          parsed.hash !== ''
        ) {
          return false;
        }
        const cleanPath = parsed.pathname === '/' ? '' : parsed.pathname.replace(/\/+$/, '');
        if (!cleanPath) return false;
        controller.setHubCoreUrl(parsed.origin);
        controller.setEndpointPath(`${cleanPath}${parsed.search}`);
        return true;
      } catch {
        return false;
      }
    },
    [controller, draft.endpointPath],
  );

  const previewColumns = React.useMemo(() => {
    if (!previewResult || previewResult.filteredDataPreview.length === 0) return [];
    const keys = new Set<string>();
    for (const row of previewResult.filteredDataPreview) {
      if (row && typeof row === 'object') {
        Object.keys(row).forEach(key => keys.add(key));
      }
    }
    return Array.from(keys);
  }, [previewResult]);

  return (
    <section
      aria-label="Kết nối dữ liệu HubCore và Kiểm soát dữ liệu AI Agent nhúng"
      className="rounded-3xl border border-slate-200 bg-white p-6 shadow-sm dark:border-slate-800 dark:bg-[#0B1324] sm:p-8"
    >
      {/* Header & Enable Switch */}
      <div className="flex flex-wrap items-start justify-between gap-4 border-b border-slate-200 pb-5 dark:border-slate-800">
        <div className="flex items-start gap-3.5">
          <div className="flex h-12 w-12 shrink-0 items-center justify-center rounded-2xl bg-cobalt-50 text-cobalt-600 dark:bg-cobalt-950 dark:text-cobalt-300">
            <Database className="h-6 w-6" />
          </div>
          <div>
            <div className="flex flex-wrap items-center gap-2">
              <h2 className="text-lg font-black text-slate-900 dark:text-white">
                Kết nối HubCore &amp; Kiểm soát dữ liệu AI Agent nhúng
              </h2>
              {isLoading ? (
                <span className="inline-flex items-center gap-1 rounded-full bg-slate-100 px-2.5 py-0.5 text-[11px] font-bold text-slate-600 dark:bg-slate-800 dark:text-slate-300">
                  <LoaderCircle className="h-3 w-3 animate-spin" />
                  Đang tải…
                </span>
              ) : (
                <span
                  className={`rounded-full px-2.5 py-0.5 text-[11px] font-bold ${
                    isDirty
                      ? 'bg-amber-100 text-amber-800 dark:bg-amber-950 dark:text-amber-200'
                      : 'bg-emerald-100 text-emerald-800 dark:bg-emerald-950 dark:text-emerald-200'
                  }`}
                >
                  {isDirty ? 'Có thay đổi chưa lưu' : 'Đã đồng bộ'}
                </span>
              )}
            </div>
            <p className="mt-1 max-w-2xl text-sm leading-6 text-slate-500">
              Cấp nguồn dữ liệu nghiệp vụ trực tiếp từ HubCore cho {botName ? <strong>{botName}</strong> : 'AI Agent'}.
              Khoá API được mã hoá phía máy chủ BlueAI và dữ liệu nhạy cảm được lọc nghiêm ngặt trước khi đưa vào ngữ cảnh AI.
            </p>
          </div>
        </div>

        <label className="inline-flex cursor-pointer items-center gap-3 rounded-2xl border border-slate-200 bg-slate-50 px-4 py-2.5 dark:border-slate-700 dark:bg-slate-900">
          <input
            type="checkbox"
            role="switch"
            aria-checked={draft.enabled}
            checked={draft.enabled}
            disabled={isLoading || isSaving}
            onChange={event => controller.setEnabled(event.target.checked)}
            className="h-4 w-4 rounded border-slate-300 text-cobalt-600 focus:ring-cobalt-500"
          />
          <span className="text-xs font-black text-slate-800 dark:text-slate-100">
            Bật kết nối dữ liệu HubCore cho AI Agent khi nhúng
          </span>
        </label>
      </div>

      {/* Load / Save / Security Banners */}
      {loadError && (
        <div
          role="alert"
          className="mt-4 flex items-center justify-between gap-3 rounded-2xl border border-amber-200 bg-amber-50 px-4 py-3 text-xs text-amber-900 dark:border-amber-900 dark:bg-amber-950/40 dark:text-amber-200"
        >
          <span className="flex items-center gap-2">
            <AlertTriangle className="h-4 w-4 shrink-0" />
            {loadError}
          </span>
          <button
            type="button"
            onClick={() => void controller.reloadConfig()}
            className="shrink-0 rounded-lg border border-amber-300 px-2.5 py-1 font-bold hover:bg-amber-100 dark:border-amber-700 dark:hover:bg-amber-900"
          >
            Thử tải lại
          </button>
        </div>
      )}

      {saveError && (
        <div
          role="alert"
          className="mt-4 flex items-center gap-2 rounded-2xl border border-rose-200 bg-rose-50 px-4 py-3 text-xs font-semibold text-rose-700 dark:border-rose-900 dark:bg-rose-950/40 dark:text-rose-300"
        >
          <AlertTriangle className="h-4 w-4 shrink-0" />
          <span>{saveError}</span>
        </div>
      )}

      {saveSuccessMessage && (
        <div
          role="status"
          className="mt-4 flex items-center gap-2 rounded-2xl border border-emerald-200 bg-emerald-50 px-4 py-3 text-xs font-semibold text-emerald-800 dark:border-emerald-900 dark:bg-emerald-950/40 dark:text-emerald-200"
        >
          <CheckCircle2 className="h-4 w-4 shrink-0" />
          <span>{saveSuccessMessage}</span>
        </div>
      )}

      {/* Connection Credentials Grid */}
      <div className="mt-6 grid gap-4 sm:grid-cols-2">
        <div className="sm:col-span-2">
          <label htmlFor={`hubcore-url-${botId}`} className={labelClass}>
            HubCore Base URL
          </label>
          <input
            id={`hubcore-url-${botId}`}
            type="url"
            value={draft.hubCoreUrl}
            disabled={isLoading || isSaving}
            onChange={event => {
              const nextValue = event.target.value;
              if (!tryAutoSplitFullHubCoreUrl(nextValue, false)) {
                controller.setHubCoreUrl(nextValue);
              }
            }}
            onBlur={event => {
              tryAutoSplitFullHubCoreUrl(event.target.value, true);
            }}
            placeholder="https://hubcore.doanhnghiep.vn hoặc URL đầy đủ https://.../api/open/v1/esim/packages"
            aria-invalid={Boolean(validationErrors.hubCoreUrl)}
            className={inputClass}
          />
          {validationErrors.hubCoreUrl ? (
            <p role="alert" className="mt-1.5 text-xs font-semibold text-rose-600">
              {validationErrors.hubCoreUrl}
            </p>
          ) : (
            <p className="mt-1.5 text-[11px] text-slate-500">
              Hỗ trợ nhập Base URL hoặc dán trọn URL API đầy đủ (tự động tách đường dẫn sang Endpoint). Yêu cầu <code>https://</code> (hoặc <code>http://localhost</code> / <code>http://127.0.0.1</code> khi phát triển).
            </p>
          )}
        </div>

        <div className="sm:col-span-2">
          <div className="mb-1.5 flex flex-wrap items-center justify-between gap-2">
            <label htmlFor={`hubcore-apikey-${botId}`} className="text-[11px] font-bold uppercase tracking-wider text-slate-500 dark:text-slate-400">
              HubCore API Key
            </label>
            <div className="flex flex-wrap items-center gap-2">
              {savedConfig?.apiKeyConfigured && !draft.clearApiKey && (
                <>
                  <span
                    data-testid="hubcore-saved-key-badge"
                    className="inline-flex items-center gap-1.5 rounded-full border border-emerald-200 bg-emerald-50 px-2.5 py-0.5 font-mono text-[11px] font-bold text-emerald-800 dark:border-emerald-800 dark:bg-emerald-950/60 dark:text-emerald-200"
                  >
                    <KeyRound className="h-3 w-3" />
                    Đã lưu khoá: {formatMaskedKeyHint(savedConfig.apiKeyHint)}
                  </span>
                  <button
                    type="button"
                    disabled={isLoading || isSaving}
                    onClick={controller.requestClearApiKey}
                    className="inline-flex items-center gap-1 rounded-lg border border-rose-200 px-2 py-0.5 text-[11px] font-bold text-rose-600 hover:bg-rose-50 disabled:opacity-40 dark:border-rose-800 dark:text-rose-300 dark:hover:bg-rose-950/40"
                  >
                    <Trash2 className="h-3 w-3" />
                    Xoá khoá đã lưu
                  </button>
                </>
              )}
              {draft.clearApiKey && (
                <div className="inline-flex items-center gap-2 rounded-full border border-amber-300 bg-amber-50 px-2.5 py-0.5 text-[11px] font-bold text-amber-900 dark:border-amber-700 dark:bg-amber-950/60 dark:text-amber-200">
                  <span>Khoá API sẽ bị xoá khi bấm Lưu</span>
                  <button
                    type="button"
                    onClick={controller.cancelClearApiKey}
                    className="underline hover:no-underline"
                  >
                    Hoàn tác
                  </button>
                </div>
              )}
            </div>
          </div>

          <div className="relative flex items-center">
            <input
              id={`hubcore-apikey-${botId}`}
              type={showDraftApiKey ? 'text' : 'password'}
              value={draft.apiKeyInput}
              disabled={isLoading || isSaving}
              onChange={event => controller.setApiKeyInput(event.target.value)}
              placeholder={
                savedConfig?.apiKeyConfigured && !draft.clearApiKey
                  ? 'Nhập khoá mới nếu muốn thay thế khoá đã lưu…'
                  : 'Nhập HubCore API Key bí mật (VD: sk_...)…'
              }
              autoComplete="new-password"
              spellCheck={false}
              className={`${inputClass} pr-10 font-mono`}
            />
            <button
              type="button"
              onClick={() => setShowDraftApiKey(current => !current)}
              disabled={!draft.apiKeyInput}
              aria-label={showDraftApiKey ? 'Ẩn khoá đang nhập' : 'Hiện khoá đang nhập'}
              className="absolute right-2.5 rounded-lg p-1 text-slate-400 hover:text-slate-700 disabled:opacity-30 dark:hover:text-slate-200"
            >
              {showDraftApiKey ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
            </button>
          </div>
          <p className="mt-1.5 text-[11px] text-slate-500">
            Hỗ trợ khoá chuẩn <code>apiKey</code> (<code>sk_...</code>), <code>X-Api-Key</code> hoặc <code>Authorization</code>; khoá được mã hoá một chiều phía máy chủ và không bao giờ xuất hiện trong <code>widget.js</code>.
          </p>
        </div>

        <div>
          <label htmlFor={`hubcore-auth-header-${botId}`} className={labelClass}>
            Header xác thực
          </label>
          <select
            id={`hubcore-auth-header-${botId}`}
            value={draft.authHeaderName}
            disabled={isLoading || isSaving}
            onChange={event => controller.setAuthHeaderName(event.target.value as HubCoreAuthHeader)}
            className={inputClass}
          >
            {HUBCORE_AUTH_HEADER_OPTIONS.map(option => (
              <option key={option.value} value={option.value}>
                {option.label}
              </option>
            ))}
          </select>
        </div>

        <div>
          <label htmlFor={`hubcore-endpoint-${botId}`} className={labelClass}>
            Endpoint lấy dữ liệu
          </label>
          <input
            id={`hubcore-endpoint-${botId}`}
            type="text"
            value={draft.endpointPath}
            disabled={isLoading || isSaving}
            onChange={event => controller.setEndpointPath(event.target.value)}
            placeholder="/api/v1/context hoặc /api/open/v1/esim/packages"
            aria-invalid={Boolean(validationErrors.endpointPath)}
            className={`${inputClass} font-mono`}
          />
          {validationErrors.endpointPath && (
            <p role="alert" className="mt-1.5 text-xs font-semibold text-rose-600">
              {validationErrors.endpointPath}
            </p>
          )}
        </div>
      </div>

      {/* Data Governance Section */}
      <div className="mt-7 rounded-2xl border border-slate-200 bg-slate-50/70 p-5 dark:border-slate-800 dark:bg-slate-900/50">
        <div className="flex items-center gap-2">
          <Shield className="h-5 w-5 text-cobalt-600 dark:text-cobalt-400" />
          <h3 className="text-sm font-black text-slate-900 dark:text-white">
            Kiểm soát dữ liệu được phép lấy từ HubCore (Data Governance)
          </h3>
        </div>
        <p className="mt-1 text-xs leading-5 text-slate-500">
          Giới hạn phạm vi nghiệp vụ (scopes), chỉ định trường được phép đọc và luôn cắt bỏ các trường nội bộ nhạy cảm trước khi tạo câu trả lời cho khách hàng trên website nhúng.
        </p>

        {/* Allowed Scopes Checkboxes */}
        <fieldset className="mt-4">
          <legend className={labelClass}>Phạm vi dữ liệu cho phép (allowedScopes)</legend>
          <div className="mt-2 grid gap-2.5 sm:grid-cols-2 lg:grid-cols-3">
            {HUBCORE_SCOPE_OPTIONS.map(scope => {
              const checked = draft.allowedScopes.includes(scope.value);
              return (
                <label
                  key={scope.value}
                  className={`flex cursor-pointer items-start gap-2.5 rounded-xl border p-3 text-left transition-colors ${
                    checked
                      ? 'border-cobalt-300 bg-cobalt-50/80 dark:border-cobalt-700 dark:bg-cobalt-950/40'
                      : 'border-slate-200 bg-white hover:border-slate-300 dark:border-slate-800 dark:bg-slate-950'
                  }`}
                >
                  <input
                    type="checkbox"
                    checked={checked}
                    disabled={isLoading || isSaving}
                    onChange={() => controller.toggleScope(scope.value)}
                    className="mt-0.5 h-4 w-4 rounded border-slate-300 text-cobalt-600 focus:ring-cobalt-500"
                  />
                  <span className="min-w-0">
                    <span className="block text-xs font-bold text-slate-800 dark:text-slate-100">
                      {scope.label}
                    </span>
                    <span className="mt-0.5 block text-[11px] leading-4 text-slate-500">
                      {scope.description}
                    </span>
                  </span>
                </label>
              );
            })}
          </div>
        </fieldset>

        {/* Allowed & Blocked Fields */}
        <div className="mt-5 grid gap-4 sm:grid-cols-2">
          <div>
            <label htmlFor={`hubcore-allowed-fields-${botId}`} className={labelClass}>
              Danh sách trường cho phép AI đọc (allowedFields)
            </label>
            <textarea
              id={`hubcore-allowed-fields-${botId}`}
              rows={3}
              value={draft.allowedFieldsText}
              disabled={isLoading || isSaving}
              onChange={event => controller.setAllowedFieldsText(event.target.value)}
              placeholder="Ví dụ: id, name, publicPrice, stockStatus, summary"
              className={`${inputClass} resize-y font-mono text-xs`}
            />
            <p className="mt-1 text-[11px] leading-4 text-slate-500">
              Phân tách bằng dấu phẩy. Để trống = cho phép mọi trường không nằm trong danh sách chặn.
            </p>
          </div>

          <div>
            <div className="mb-1.5 flex items-center justify-between gap-2">
              <label htmlFor={`hubcore-blocked-fields-${botId}`} className="text-[11px] font-bold uppercase tracking-wider text-slate-500 dark:text-slate-400">
                Danh sách trường nhạy cảm luôn chặn (blockedFields)
              </label>
              <button
                type="button"
                disabled={isLoading || isSaving}
                onClick={controller.applySuggestedBlockedFields}
                className="text-[11px] font-bold text-cobalt-600 hover:underline dark:text-cobalt-300"
              >
                + Điền gợi ý mặc định
              </button>
            </div>
            <textarea
              id={`hubcore-blocked-fields-${botId}`}
              rows={3}
              value={draft.blockedFieldsText}
              disabled={isLoading || isSaving}
              onChange={event => controller.setBlockedFieldsText(event.target.value)}
              placeholder={DEFAULT_HUBCORE_BLOCKED_FIELDS.join(', ')}
              className={`${inputClass} resize-y font-mono text-xs`}
            />
            <p className="mt-1 text-[11px] leading-4 text-slate-500">
              Luôn bị loại bỏ khỏi bản ghi trước khi đưa vào AI Agent nhúng (mặc định gợi ý: <code>{DEFAULT_HUBCORE_BLOCKED_FIELDS.join(', ')}</code>).
            </p>
          </div>
        </div>

        {/* Max Records & Timeout */}
        <div className="mt-4 grid gap-4 sm:grid-cols-2">
          <div>
            <label htmlFor={`hubcore-max-records-${botId}`} className={labelClass}>
              Số bản ghi tối đa mỗi truy vấn (maxRecords: {HUBCORE_MIN_RECORDS}–{HUBCORE_MAX_RECORDS})
            </label>
            <input
              id={`hubcore-max-records-${botId}`}
              type="number"
              min={HUBCORE_MIN_RECORDS}
              max={HUBCORE_MAX_RECORDS}
              step={1}
              value={draft.maxRecordsInput}
              disabled={isLoading || isSaving}
              onChange={event => controller.setMaxRecordsInput(event.target.value)}
              aria-invalid={Boolean(validationErrors.maxRecords)}
              className={inputClass}
            />
            {validationErrors.maxRecords && (
              <p role="alert" className="mt-1 text-xs font-semibold text-rose-600">
                {validationErrors.maxRecords}
              </p>
            )}
          </div>

          <div>
            <label htmlFor={`hubcore-timeout-${botId}`} className={labelClass}>
              Thời gian chờ tối đa (timeoutMs: {HUBCORE_MIN_TIMEOUT_MS}–{HUBCORE_MAX_TIMEOUT_MS} ms)
            </label>
            <input
              id={`hubcore-timeout-${botId}`}
              type="number"
              min={HUBCORE_MIN_TIMEOUT_MS}
              max={HUBCORE_MAX_TIMEOUT_MS}
              step={100}
              value={draft.timeoutMsInput}
              disabled={isLoading || isSaving}
              onChange={event => controller.setTimeoutMsInput(event.target.value)}
              aria-invalid={Boolean(validationErrors.timeoutMs)}
              className={inputClass}
            />
            {validationErrors.timeoutMs && (
              <p role="alert" className="mt-1 text-xs font-semibold text-rose-600">
                {validationErrors.timeoutMs}
              </p>
            )}
          </div>
        </div>
      </div>

      {/* Test Query & Action Buttons */}
      <div className="mt-6 flex flex-col gap-3 border-t border-slate-200 pt-5 dark:border-slate-800">
        <div className="grid gap-3 sm:grid-cols-[minmax(0,1fr)_auto]">
          <div>
            <label htmlFor={`hubcore-sample-query-${botId}`} className={labelClass}>
              Từ khoá / Câu hỏi thử nghiệm (tuỳ chọn khi kiểm tra kết nối)
            </label>
            <input
              id={`hubcore-sample-query-${botId}`}
              type="text"
              value={draft.sampleQuery}
              disabled={isLoading || isTesting}
              onChange={event => controller.setSampleQuery(event.target.value)}
              placeholder="Ví dụ: Gói cước doanh nghiệp Nhật Bản 7 ngày"
              className={inputClass}
            />
          </div>
          <div className="flex flex-wrap items-end gap-2">
            {isDirty && (
              <button
                type="button"
                disabled={isLoading || isSaving || isTesting}
                onClick={controller.resetDraft}
                className="inline-flex items-center gap-1.5 rounded-xl border border-slate-200 bg-white px-3.5 py-2 text-xs font-bold text-slate-600 hover:bg-slate-50 disabled:opacity-45 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-300"
              >
                <RotateCcw className="h-3.5 w-3.5" />
                Hoàn tác
              </button>
            )}
            <button
              type="button"
              disabled={isLoading || isTesting || isSaving}
              onClick={() => void controller.testPreview()}
              className="inline-flex items-center gap-2 rounded-xl border border-cobalt-200 bg-cobalt-50 px-4 py-2.5 text-xs font-bold text-cobalt-700 hover:bg-cobalt-100 disabled:cursor-not-allowed disabled:opacity-50 dark:border-cobalt-800 dark:bg-cobalt-950 dark:text-cobalt-200"
            >
              {isTesting ? <LoaderCircle className="h-4 w-4 animate-spin" /> : <FlaskConical className="h-4 w-4" />}
              Kiểm tra kết nối &amp; Xem trước dữ liệu lọc
            </button>
            <button
              type="button"
              disabled={isLoading || isSaving}
              onClick={() => void controller.saveConfig()}
              className="inline-flex items-center gap-2 rounded-xl bg-cobalt-600 px-4 py-2.5 text-xs font-bold text-white shadow-md shadow-cobalt-500/20 hover:bg-cobalt-700 disabled:cursor-not-allowed disabled:opacity-50"
            >
              {isSaving ? <LoaderCircle className="h-4 w-4 animate-spin" /> : <Save className="h-4 w-4" />}
              Lưu cấu hình HubCore
            </button>
          </div>
        </div>
        {isPublished && (
          <p className="text-[11px] text-slate-500">
            Lưu ý: Bot đang ở trạng thái <strong>PUBLISHED</strong>. Sau khi lưu cấu hình HubCore, hãy bấm nút <strong>Phát hành</strong> trên thanh công cụ để ghim cấu hình mới vào phiên bản widget đang nhúng.
          </p>
        )}
      </div>

      {/* Preview Error */}
      {previewError && (
        <div
          role="alert"
          className="mt-5 flex items-center gap-2 rounded-2xl border border-rose-200 bg-rose-50 px-4 py-3 text-xs font-semibold text-rose-700 dark:border-rose-900 dark:bg-rose-950/40 dark:text-rose-300"
        >
          <AlertTriangle className="h-4 w-4 shrink-0" />
          <span>{previewError}</span>
        </div>
      )}

      {/* Live Preview Results */}
      {previewResult && (
        <div
          data-testid="hubcore-preview-result"
          className="mt-5 overflow-hidden rounded-2xl border border-slate-200 bg-white dark:border-slate-800 dark:bg-slate-950"
        >
          <div className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-200 bg-slate-50 px-4 py-3 dark:border-slate-800 dark:bg-slate-900">
            <div className="flex flex-wrap items-center gap-2.5">
              <span
                className={`inline-flex items-center gap-1.5 rounded-full px-2.5 py-1 text-xs font-black ${
                  previewResult.reachable
                    ? 'bg-emerald-100 text-emerald-800 dark:bg-emerald-950 dark:text-emerald-200'
                    : 'bg-rose-100 text-rose-800 dark:bg-rose-950 dark:text-rose-200'
                }`}
              >
                {previewResult.reachable ? <CheckCircle2 className="h-3.5 w-3.5" /> : <AlertTriangle className="h-3.5 w-3.5" />}
                {previewResult.reachable ? 'Kết nối thành công' : 'Không thể kết nối'}
              </span>
              <span className="rounded-lg border border-slate-200 bg-white px-2.5 py-1 font-mono text-xs font-bold text-slate-700 dark:border-slate-700 dark:bg-slate-950 dark:text-slate-200">
                HTTP {previewResult.statusCode}
              </span>
              <span className="rounded-lg border border-slate-200 bg-white px-2.5 py-1 font-mono text-xs font-bold text-slate-700 dark:border-slate-700 dark:bg-slate-950 dark:text-slate-200">
                {previewResult.latencyMs} ms
              </span>
              <span className="text-xs font-semibold text-slate-600 dark:text-slate-300">
                Trả về <strong>{previewResult.returnedRecords}</strong> / {previewResult.totalRawRecords} bản ghi
              </span>
            </div>

            <div className="inline-flex rounded-xl border border-slate-200 bg-white p-0.5 dark:border-slate-700 dark:bg-slate-950">
              <button
                type="button"
                onClick={() => setPreviewMode('table')}
                className={`inline-flex items-center gap-1 rounded-lg px-2.5 py-1 text-[11px] font-bold ${
                  previewMode === 'table'
                    ? 'bg-cobalt-600 text-white'
                    : 'text-slate-600 hover:text-slate-900 dark:text-slate-300'
                }`}
              >
                <Table className="h-3.5 w-3.5" />
                Bảng
              </button>
              <button
                type="button"
                onClick={() => setPreviewMode('json')}
                className={`inline-flex items-center gap-1 rounded-lg px-2.5 py-1 text-[11px] font-bold ${
                  previewMode === 'json'
                    ? 'bg-cobalt-600 text-white'
                    : 'text-slate-600 hover:text-slate-900 dark:text-slate-300'
                }`}
              >
                <Braces className="h-3.5 w-3.5" />
                JSON
              </button>
            </div>
          </div>

          <div className="space-y-3 p-4">
            {previewResult.message && (
              <p className="text-xs text-slate-600 dark:text-slate-300">{previewResult.message}</p>
            )}

            {/* Stripped Fields Badges */}
            <div className="flex flex-wrap items-center gap-1.5">
              <span className="text-[11px] font-bold uppercase tracking-wider text-slate-500">
                Trường nhạy cảm đã loại bỏ:
              </span>
              {previewResult.strippedFields.length === 0 ? (
                <span className="rounded-full bg-slate-100 px-2.5 py-0.5 text-[11px] font-medium text-slate-600 dark:bg-slate-800 dark:text-slate-300">
                  Không có trường nào bị loại bỏ
                </span>
              ) : (
                previewResult.strippedFields.map(field => (
                  <span
                    key={field}
                    data-testid={`stripped-field-${field}`}
                    className="rounded-full border border-amber-200 bg-amber-50 px-2.5 py-0.5 font-mono text-[11px] font-bold text-amber-800 dark:border-amber-800 dark:bg-amber-950/60 dark:text-amber-200"
                  >
                    − {field}
                  </span>
                ))
              )}
            </div>

            {/* Filtered Data Preview */}
            {previewResult.filteredDataPreview.length === 0 ? (
              <p className="rounded-xl border border-dashed border-slate-200 px-4 py-6 text-center text-xs text-slate-400 dark:border-slate-800">
                Không có bản ghi dữ liệu sau khi áp dụng bộ lọc Data Governance.
              </p>
            ) : previewMode === 'table' ? (
              <div className="overflow-x-auto rounded-xl border border-slate-200 dark:border-slate-800">
                <table className="min-w-full divide-y divide-slate-200 text-left text-xs dark:divide-slate-800">
                  <thead className="bg-slate-50 dark:bg-slate-900">
                    <tr>
                      {previewColumns.map(column => (
                        <th
                          key={column}
                          scope="col"
                          className="whitespace-nowrap px-3 py-2 font-mono text-[11px] font-bold text-slate-600 dark:text-slate-300"
                        >
                          {column}
                        </th>
                      ))}
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-100 bg-white dark:divide-slate-800/70 dark:bg-slate-950">
                    {previewResult.filteredDataPreview.map((row, rowIndex) => (
                      <tr key={rowIndex}>
                        {previewColumns.map(column => (
                          <td
                            key={column}
                            className="max-w-xs truncate px-3 py-2 text-slate-700 dark:text-slate-200"
                            title={formatCellValue(row[column])}
                          >
                            {formatCellValue(row[column])}
                          </td>
                        ))}
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            ) : (
              <pre className="max-h-80 overflow-auto rounded-xl bg-slate-950 p-4 font-mono text-xs leading-6 text-cyan-200">
                <code>{JSON.stringify(previewResult.filteredDataPreview, null, 2)}</code>
              </pre>
            )}
          </div>
        </div>
      )}
    </section>
  );
};
