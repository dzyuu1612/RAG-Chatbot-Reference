import React, { useEffect, useState } from 'react';
import {
  Check,
  Code2,
  Copy,
  Globe,
  KeyRound,
  Plus,
  ShieldAlert,
  Terminal,
  Trash2,
  Webhook,
} from 'lucide-react';
import {
  buildCustomerEmbedSnippet,
  buildExternalCustomerApiExamples,
  type CreateCustomerIngestionKeyRequest,
  type CreateCustomerIngestionKeyResponse,
  type CustomerIngestionKeyView,
} from '../../models/customer/customerTypes';
import { Badge } from '../ui/Badge';
import { Button } from '../ui/Button';
import { Card } from '../ui/Card';

export interface CustomerEmbedAndApiPanelProps {
  keys: CustomerIngestionKeyView[];
  loadingKeys: boolean;
  creatingKey: boolean;
  revokingKeyId: string | null;
  newlyCreatedKey: CreateCustomerIngestionKeyResponse | null;
  onCreateKey: (payload: CreateCustomerIngestionKeyRequest) => Promise<CreateCustomerIngestionKeyResponse | null>;
  onDismissCreatedKey: () => void;
  onRevokeKey: (id: string) => Promise<boolean>;
  onNotify?: (message: string, type?: 'success' | 'info' | 'warning') => void;
}

export const CustomerEmbedAndApiPanel: React.FC<CustomerEmbedAndApiPanelProps> = ({
  keys,
  loadingKeys,
  creatingKey,
  revokingKeyId,
  newlyCreatedKey,
  onCreateKey,
  onDismissCreatedKey,
  onRevokeKey,
  onNotify,
}) => {
  const defaultOrigin = typeof window !== 'undefined' && window.location?.origin
    ? window.location.origin
    : 'https://blueai.yourcompany.vn';

  const [keyName, setKeyName] = useState('');
  const [allowedOrigins, setAllowedOrigins] = useState('');
  const [allowEmbedRead, setAllowEmbedRead] = useState(true);
  const [confirmRevokeId, setConfirmRevokeId] = useState<string | null>(null);

  const [embedMode, setEmbedMode] = useState<'capture' | 'profile'>('capture');
  const [selectedEmbedKey, setSelectedEmbedKey] = useState('');
  const [baseUrl, setBaseUrl] = useState(defaultOrigin);
  const [primaryColor, setPrimaryColor] = useState('#1e4fd8');
  const [embedTitle, setEmbedTitle] = useState('Kết nối cùng BlueAI');
  const [sampleExternalId, setSampleExternalId] = useState('CUS-1001');
  const [sampleApiToken, setSampleApiToken] = useState('YOUR_X_CUSTOMER_API_KEY');
  const [copiedId, setCopiedId] = useState<string | null>(null);

  useEffect(() => {
    if (!selectedEmbedKey && keys.length > 0) {
      setSelectedEmbedKey(keys[0].embedPublicKey);
    }
  }, [keys, selectedEmbedKey]);

  useEffect(() => {
    if (newlyCreatedKey) {
      setSelectedEmbedKey(newlyCreatedKey.key.embedPublicKey);
    }
  }, [newlyCreatedKey]);

  const copyText = async (id: string, text: string, label: string) => {
    try {
      if (typeof navigator !== 'undefined' && navigator.clipboard?.writeText) {
        await navigator.clipboard.writeText(text);
      }
      setCopiedId(id);
      onNotify?.(`Đã sao chép ${label}.`, 'success');
      window.setTimeout(() => {
        setCopiedId(current => (current === id ? null : current));
      }, 2000);
    } catch {
      onNotify?.('Trình duyệt chặn quyền sao chép tự động. Hãy chọn và copy thủ công.', 'warning');
    }
  };

  const handleCreateKey = async (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (!keyName.trim()) return;
    const created = await onCreateKey({
      name: keyName.trim(),
      allowedOrigins: allowedOrigins.trim() || undefined,
      allowEmbedRead,
    });
    if (created) {
      setKeyName('');
      setAllowedOrigins('');
    }
  };

  const activeSnippet = buildCustomerEmbedSnippet({
    baseUrl,
    embedPublicKey: selectedEmbedKey || 'emb_public_key_demo',
    mode: embedMode,
    primaryColor,
    title: embedTitle,
    externalId: sampleExternalId,
    apiToken: sampleApiToken,
  });

  const apiExamples = buildExternalCustomerApiExamples(
    baseUrl,
    newlyCreatedKey?.rawApiKey || 'YOUR_X_CUSTOMER_API_KEY',
  );

  return (
    <div className="space-y-6">
      {/* One-time Raw API Key Banner */}
      {newlyCreatedKey && (
        <div
          role="region"
          aria-label="Khóa API vừa tạo"
          className="rounded-2xl border border-emerald-300 bg-emerald-50/90 p-5 text-emerald-950 shadow-sm dark:border-emerald-800 dark:bg-emerald-950/40 dark:text-emerald-100"
        >
          <div className="flex flex-wrap items-start justify-between gap-4">
            <div className="space-y-1">
              <div className="flex items-center gap-2">
                <ShieldAlert className="h-5 w-5 text-emerald-600 dark:text-emerald-400" />
                <h3 className="text-sm font-bold">
                  Khóa bí mật cho "{newlyCreatedKey.key.name}" (chỉ hiển thị một lần duy nhất!)
                </h3>
              </div>
              <p className="text-xs text-emerald-800 dark:text-emerald-300">
                Sao chép ngay <code className="font-mono font-bold">rawApiKey</code> bên dưới để cấu hình vào CRM/ERP hoặc thẻ nhúng hồ sơ. Máy chủ chỉ lưu bản băm một chiều.
              </p>
            </div>
            <Button variant="outline" size="sm" onClick={onDismissCreatedKey}>
              Đã sao chép & ẩn
            </Button>
          </div>

          <div className="mt-4 grid gap-3 lg:grid-cols-2">
            <div className="rounded-xl border border-emerald-200 bg-white p-3 dark:border-emerald-800/80 dark:bg-slate-900">
              <p className="text-[11px] font-bold uppercase text-slate-400">Secret API Key (X-Customer-Api-Key)</p>
              <div className="mt-1.5 flex items-center justify-between gap-2">
                <code className="truncate font-mono text-xs font-bold text-slate-900 dark:text-slate-100" data-testid="raw-api-key-value">
                  {newlyCreatedKey.rawApiKey}
                </code>
                <Button
                  variant="soft"
                  size="sm"
                  onClick={() => void copyText('raw-key', newlyCreatedKey.rawApiKey, 'Secret API Key')}
                >
                  {copiedId === 'raw-key' ? <Check className="h-3.5 w-3.5" /> : <Copy className="h-3.5 w-3.5" />}
                  Sao chép API Key
                </Button>
              </div>
            </div>

            <div className="rounded-xl border border-emerald-200 bg-white p-3 dark:border-emerald-800/80 dark:bg-slate-900">
              <p className="text-[11px] font-bold uppercase text-slate-400">Embed Public Key (data-embed-key)</p>
              <div className="mt-1.5 flex items-center justify-between gap-2">
                <code className="truncate font-mono text-xs font-bold text-slate-900 dark:text-slate-100">
                  {newlyCreatedKey.key.embedPublicKey}
                </code>
                <Button
                  variant="soft"
                  size="sm"
                  onClick={() => void copyText('embed-key', newlyCreatedKey.key.embedPublicKey, 'Embed Public Key')}
                >
                  {copiedId === 'embed-key' ? <Check className="h-3.5 w-3.5" /> : <Copy className="h-3.5 w-3.5" />}
                  Sao chép Embed Key
                </Button>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Section 1: Create & Manage Ingestion / Embed Keys */}
      <div className="grid gap-6 xl:grid-cols-[0.9fr_1.1fr]">
        <Card className="p-5">
          <h2 className="flex items-center gap-2 text-base font-bold text-slate-900 dark:text-slate-100">
            <KeyRound className="h-4 w-4 text-cobalt-600" />
            Tạo Khóa Kết nối Website & Hệ thống ngoài
          </h2>
          <p className="mt-1 text-xs leading-relaxed text-slate-500 dark:text-slate-400">
            Mỗi khóa cấp đồng thời một <strong>Embed Public Key</strong> (dùng cho <code>customer-embed.js</code>) và một <strong>Secret API Key</strong> (dùng cho header <code>X-Customer-Api-Key</code>).
          </p>

          <form onSubmit={handleCreateKey} className="mt-4 space-y-3.5">
            <label className="block">
              <span className="mb-1 block text-xs font-semibold text-slate-600 dark:text-slate-300">
                Tên kết nối / Hệ thống
              </span>
              <input
                required
                type="text"
                maxLength={120}
                value={keyName}
                onChange={e => setKeyName(e.target.value)}
                placeholder="VD: Website Landing Page B2B hoặc Salesforce CRM"
                className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-900"
              />
            </label>

            <label className="block">
              <span className="mb-1 block text-xs font-semibold text-slate-600 dark:text-slate-300">
                Allowed Origins (CORS cho Website nhúng, phân tách dấu phẩy)
              </span>
              <input
                type="text"
                maxLength={500}
                value={allowedOrigins}
                onChange={e => setAllowedOrigins(e.target.value)}
                placeholder="https://shop.partner.vn, https://portal.enterprise.vn (để trống = *)"
                className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-sm font-mono dark:border-slate-700 dark:bg-slate-900"
              />
            </label>

            <label className="flex items-start gap-2.5 rounded-xl border border-slate-200/80 bg-slate-50/70 p-3 text-xs dark:border-slate-800 dark:bg-slate-900/60">
              <input
                type="checkbox"
                checked={allowEmbedRead}
                onChange={e => setAllowEmbedRead(e.target.checked)}
                className="mt-0.5 h-4 w-4 rounded border-slate-300 text-cobalt-600"
              />
              <span>
                <strong className="block text-slate-800 dark:text-slate-200">
                  Cho phép đọc thẻ Hồ sơ khách hàng qua Embed (allowEmbedRead)
                </strong>
                <span className="text-slate-500 dark:text-slate-400">
                  Bật khi bạn cần nhúng thẻ <code>data-mode="profile"</code> hiển thị thông tin khách hàng sang hệ thống nội bộ / đối tác.
                </span>
              </span>
            </label>

            <Button type="submit" variant="primary" className="w-full" loading={creatingKey}>
              <Plus className="h-4 w-4" />
              Tạo khóa kết nối
            </Button>
          </form>
        </Card>

        <Card className="overflow-hidden">
          <div className="border-b border-slate-200/80 p-5 dark:border-slate-800">
            <h2 className="flex items-center gap-2 text-base font-bold text-slate-900 dark:text-slate-100">
              <Globe className="h-4 w-4 text-cobalt-600" />
              Danh sách Khóa đang hoạt động ({keys.length})
            </h2>
            <p className="mt-1 text-xs text-slate-500">
              Chọn một khóa bên dưới để nạp trực tiếp vào trình tạo mã nhúng Website.
            </p>
          </div>

          <div className="overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="bg-slate-50 text-slate-500 dark:bg-slate-900/80">
                <tr>
                  <th className="p-3.5">Tên kết nối</th>
                  <th className="p-3.5">Embed Public Key / Prefix</th>
                  <th className="p-3.5">Quyền & Origin</th>
                  <th className="p-3.5 text-right">Thao tác</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
                {keys.map(k => (
                  <tr key={k.id} className="hover:bg-slate-50/60 dark:hover:bg-slate-900/40">
                    <td className="p-3.5">
                      <p className="font-bold text-slate-800 dark:text-slate-100">{k.name}</p>
                      <p className="text-[11px] text-slate-400">
                        {k.lastUsedAt ? `Dùng gần nhất: ${new Date(k.lastUsedAt).toLocaleDateString('vi-VN')}` : 'Chưa phát sinh gọi API'}
                      </p>
                    </td>
                    <td className="p-3.5 font-mono">
                      <p className="font-semibold text-cobalt-700 dark:text-cobalt-300">{k.embedPublicKey}</p>
                      <p className="text-[11px] text-slate-400">API Key: {k.keyPrefix}••••</p>
                    </td>
                    <td className="p-3.5">
                      <div className="flex flex-wrap gap-1">
                        <Badge variant={k.allowEmbedRead ? 'confirmed' : 'subtle'} size="sm">
                          {k.allowEmbedRead ? 'Capture + Profile' : 'Chỉ Capture'}
                        </Badge>
                      </div>
                      <p className="mt-1 truncate max-w-44 font-mono text-[11px] text-slate-500">
                        {k.allowedOrigins || '*'}
                      </p>
                    </td>
                    <td className="p-3.5 text-right">
                      <div className="flex items-center justify-end gap-1.5">
                        <Button
                          variant="soft"
                          size="sm"
                          onClick={() => setSelectedEmbedKey(k.embedPublicKey)}
                        >
                          Dùng mã nhúng
                        </Button>
                        {confirmRevokeId === k.id ? (
                          <>
                            <Button
                              variant="danger"
                              size="sm"
                              loading={revokingKeyId === k.id}
                              onClick={async () => {
                                await onRevokeKey(k.id);
                                setConfirmRevokeId(null);
                              }}
                            >
                              Xác nhận
                            </Button>
                            <Button variant="ghost" size="sm" onClick={() => setConfirmRevokeId(null)}>
                              Hủy
                            </Button>
                          </>
                        ) : (
                          <Button
                            variant="outline"
                            size="sm"
                            aria-label={`Thu hồi khóa ${k.name}`}
                            onClick={() => setConfirmRevokeId(k.id)}
                          >
                            <Trash2 className="h-3.5 w-3.5 text-rose-500" />
                          </Button>
                        )}
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
            {!loadingKeys && keys.length === 0 && (
              <p className="p-6 text-center text-xs text-slate-500">
                Chưa có khóa kết nối nào. Hãy tạo một khóa mới ở khung bên trái để lấy mã nhúng và API Key.
              </p>
            )}
          </div>
        </Card>
      </div>

      {/* Section 2: Interactive Website Embed Generator (customer-embed.js) */}
      <Card className="p-5 space-y-4">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div>
            <h2 className="flex items-center gap-2 text-base font-bold text-slate-900 dark:text-slate-100">
              <Code2 className="h-5 w-5 text-cobalt-600" />
              Mã nhúng sang Website khác (customer-embed.js — Shadow DOM cô lập CSS & chống XSS)
            </h2>
            <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
              Dán đoạn mã HTML bên dưới vào bất kỳ Website bán hàng, WordPress, Webflow hoặc trang quản trị đối tác để thu thập Lead hoặc hiển thị thẻ thông tin khách hàng 360°.
            </p>
          </div>

          <div className="inline-flex rounded-xl border border-slate-200 bg-slate-100/80 p-1 dark:border-slate-700 dark:bg-slate-900">
            <button
              type="button"
              onClick={() => setEmbedMode('capture')}
              className={`rounded-lg px-3 py-1.5 text-xs font-bold transition-colors ${
                embedMode === 'capture'
                  ? 'bg-cobalt-600 text-white shadow-xs'
                  : 'text-slate-600 hover:text-slate-900 dark:text-slate-300'
              }`}
            >
              1. Form Thu thập Lead (capture)
            </button>
            <button
              type="button"
              onClick={() => setEmbedMode('profile')}
              className={`rounded-lg px-3 py-1.5 text-xs font-bold transition-colors ${
                embedMode === 'profile'
                  ? 'bg-cobalt-600 text-white shadow-xs'
                  : 'text-slate-600 hover:text-slate-900 dark:text-slate-300'
              }`}
            >
              2. Thẻ Hồ sơ Khách hàng (profile)
            </button>
          </div>
        </div>

        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
          <label className="block">
            <span className="mb-1 block text-xs font-semibold text-slate-600 dark:text-slate-300">Embed Public Key</span>
            <input
              type="text"
              value={selectedEmbedKey}
              onChange={e => setSelectedEmbedKey(e.target.value)}
              placeholder="emb_public_key_demo"
              className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs font-mono dark:border-slate-700 dark:bg-slate-900"
            />
          </label>

          <label className="block">
            <span className="mb-1 block text-xs font-semibold text-slate-600 dark:text-slate-300">Host BlueAI</span>
            <input
              type="url"
              value={baseUrl}
              onChange={e => setBaseUrl(e.target.value)}
              className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs font-mono dark:border-slate-700 dark:bg-slate-900"
            />
          </label>

          <label className="block">
            <span className="mb-1 block text-xs font-semibold text-slate-600 dark:text-slate-300">Tiêu đề Widget</span>
            <input
              type="text"
              value={embedTitle}
              onChange={e => setEmbedTitle(e.target.value)}
              className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs dark:border-slate-700 dark:bg-slate-900"
            />
          </label>

          <label className="block">
            <span className="mb-1 block text-xs font-semibold text-slate-600 dark:text-slate-300">Màu chủ đạo</span>
            <input
              type="text"
              value={primaryColor}
              onChange={e => setPrimaryColor(e.target.value)}
              placeholder="#1e4fd8"
              className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs font-mono dark:border-slate-700 dark:bg-slate-900"
            />
          </label>
        </div>

        {embedMode === 'profile' && (
          <div className="grid gap-3 rounded-xl border border-cobalt-200/70 bg-cobalt-50/40 p-3.5 sm:grid-cols-2 dark:border-cobalt-900/60 dark:bg-cobalt-950/20">
            <label className="block">
              <span className="mb-1 block text-xs font-semibold text-slate-700 dark:text-slate-300">
                Mã khách hàng cần hiển thị (data-external-id)
              </span>
              <input
                type="text"
                value={sampleExternalId}
                onChange={e => setSampleExternalId(e.target.value)}
                placeholder="CUS-1001"
                className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs font-mono dark:border-slate-700 dark:bg-slate-900"
              />
            </label>
            <label className="block">
              <span className="mb-1 block text-xs font-semibold text-slate-700 dark:text-slate-300">
                Token xác thực đọc hồ sơ (data-api-token)
              </span>
              <input
                type="text"
                value={sampleApiToken}
                onChange={e => setSampleApiToken(e.target.value)}
                placeholder="YOUR_X_CUSTOMER_API_KEY"
                className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs font-mono dark:border-slate-700 dark:bg-slate-900"
              />
            </label>
          </div>
        )}

        <div className="relative rounded-2xl bg-slate-950 p-4 text-slate-100">
          <div className="mb-2 flex items-center justify-between">
            <span className="font-mono text-[11px] text-slate-400">
              HTML Embed Snippet ({embedMode === 'capture' ? 'data-mode="capture"' : 'data-mode="profile"'})
            </span>
            <Button
              variant="secondary"
              size="sm"
              onClick={() => void copyText('embed-snippet', activeSnippet, 'mã nhúng HTML')}
            >
              {copiedId === 'embed-snippet' ? <Check className="h-3.5 w-3.5" /> : <Copy className="h-3.5 w-3.5" />}
              Sao chép mã nhúng
            </Button>
          </div>
          <pre className="overflow-x-auto font-mono text-xs leading-relaxed text-cyan-200" data-testid="embed-snippet-code">
            <code>{activeSnippet}</code>
          </pre>
        </div>
      </Card>

      {/* Section 3: External System REST API / Webhook Documentation */}
      <Card className="p-5 space-y-5">
        <div>
          <h2 className="flex items-center gap-2 text-base font-bold text-slate-900 dark:text-slate-100">
            <Webhook className="h-5 w-5 text-cobalt-600" />
            Tài liệu REST API / Webhook cho Hệ thống khác đẩy dữ liệu vào BlueAI
          </h2>
          <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
            Sử dụng header xác thực <code className="rounded bg-slate-100 px-1.5 py-0.5 font-mono font-semibold text-cobalt-700 dark:bg-slate-800 dark:text-cobalt-300">X-Customer-Api-Key</code> để đồng bộ hồ sơ khách hàng theo thời gian thực từ CRM, ERP, tổng đài CSKH hoặc cổng thanh toán.
          </p>
        </div>

        <div className="grid gap-4 lg:grid-cols-3">
          {/* Endpoint 1: Single Upsert */}
          <div className="flex flex-col rounded-2xl border border-slate-200/80 bg-slate-50/50 p-4 dark:border-slate-800 dark:bg-slate-900/40">
            <div className="mb-2 flex items-center justify-between gap-2">
              <Badge variant="confirmed" size="sm" className="font-mono">POST /api/v1/external/customers</Badge>
              <button
                type="button"
                onClick={() => void copyText('curl-single', apiExamples.upsertSingleCurl, 'lệnh curl POST đơn lẻ')}
                className="inline-flex items-center gap-1 text-xs font-semibold text-cobalt-600 hover:underline dark:text-cobalt-400"
              >
                <Copy className="h-3 w-3" />
                Copy
              </button>
            </div>
            <p className="mb-3 text-xs text-slate-600 dark:text-slate-400">
              Đẩy mới hoặc cập nhật (upsert theo <code>externalId</code> / <code>email</code> / <code>phone</code>) 1 hồ sơ khách hàng.
            </p>
            <pre className="mt-auto max-h-56 overflow-auto rounded-xl bg-slate-950 p-3 font-mono text-[11px] leading-relaxed text-emerald-200">
              <code>{apiExamples.upsertSingleCurl}</code>
            </pre>
          </div>

          {/* Endpoint 2: Batch Upsert */}
          <div className="flex flex-col rounded-2xl border border-slate-200/80 bg-slate-50/50 p-4 dark:border-slate-800 dark:bg-slate-900/40">
            <div className="mb-2 flex items-center justify-between gap-2">
              <Badge variant="proposal" size="sm" className="font-mono">POST /api/v1/external/customers/batch</Badge>
              <button
                type="button"
                onClick={() => void copyText('curl-batch', apiExamples.upsertBatchCurl, 'lệnh curl POST batch')}
                className="inline-flex items-center gap-1 text-xs font-semibold text-cobalt-600 hover:underline dark:text-cobalt-400"
              >
                <Copy className="h-3 w-3" />
                Copy
              </button>
            </div>
            <p className="mb-3 text-xs text-slate-600 dark:text-slate-400">
              Đồng bộ hàng loạt danh sách khách hàng từ tiến trình ETL, chiến dịch Marketing hoặc ERP định kỳ.
            </p>
            <pre className="mt-auto max-h-56 overflow-auto rounded-xl bg-slate-950 p-3 font-mono text-[11px] leading-relaxed text-indigo-200">
              <code>{apiExamples.upsertBatchCurl}</code>
            </pre>
          </div>

          {/* Endpoint 3: Get by externalId */}
          <div className="flex flex-col rounded-2xl border border-slate-200/80 bg-slate-50/50 p-4 dark:border-slate-800 dark:bg-slate-900/40">
            <div className="mb-2 flex items-center justify-between gap-2">
              <Badge variant="default" size="sm" className="font-mono">GET /api/v1/external/customers/&#123;externalId&#125;</Badge>
              <button
                type="button"
                onClick={() => void copyText('curl-get', apiExamples.getByExternalIdCurl, 'lệnh curl GET theo externalId')}
                className="inline-flex items-center gap-1 text-xs font-semibold text-cobalt-600 hover:underline dark:text-cobalt-400"
              >
                <Copy className="h-3 w-3" />
                Copy
              </button>
            </div>
            <p className="mb-3 text-xs text-slate-600 dark:text-slate-400">
              Truy vấn ngược hồ sơ 360° (bao gồm nhu cầu AI tóm tắt từ chat) về hệ thống CRM/CSKH bên ngoài.
            </p>
            <pre className="mt-auto max-h-56 overflow-auto rounded-xl bg-slate-950 p-3 font-mono text-[11px] leading-relaxed text-amber-200">
              <code>{apiExamples.getByExternalIdCurl}</code>
            </pre>
            <div className="mt-2 flex items-center gap-1.5 text-[11px] text-slate-500">
              <Terminal className="h-3.5 w-3.5 shrink-0 text-cobalt-600" />
              <span>Xác thực bắt buộc: <code>X-Customer-Api-Key</code></span>
            </div>
          </div>
        </div>
      </Card>
    </div>
  );
};
