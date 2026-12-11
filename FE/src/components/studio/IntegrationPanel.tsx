import React from 'react';
import { Check, CheckCircle2, Code2, Copy, Globe, MessageSquare, Rocket, ShieldCheck, Sparkles } from 'lucide-react';
import type { StudioBotConfiguration } from '../../api/blueAiApi';
import type { HubCoreApi } from '../../api/hubCoreApi';
import { HubCoreConnectorView } from '../hubcore/HubCoreConnectorView';
import { inputClass, labelClass } from './StudioPrimitives';

export const WIDGET_LANGUAGE_PRESETS = [
  { value: 'auto', label: 'Tự động (theo <html lang> / trình duyệt)' },
  { value: 'vi', label: 'Tiếng Việt (vi)' },
  { value: 'en', label: 'English (en)' },
  { value: 'fr-FR', label: 'Français (fr-FR)' },
  { value: 'ja-JP', label: '日本語 (ja-JP)' },
  { value: 'ko-KR', label: '한국어 (ko-KR)' },
  { value: 'ru-RU', label: 'Русский (ru-RU)' },
  { value: 'zh-CN', label: '简体中文 (zh-CN)' },
  { value: 'zh-TW', label: '繁體中文 — Đài Loan (zh-TW)' },
  { value: 'zh-HK', label: '繁體中文 — Hồng Kông (zh-HK)' },
  { value: 'es-ES', label: 'Español (es-ES)' },
  { value: 'pt-PT', label: 'Português (pt-PT)' },
  { value: 'de-DE', label: 'Deutsch (de-DE)' },
  { value: 'it-IT', label: 'Italiano (it-IT)' },
  { value: 'th-TH', label: 'ภาษาไทย (th-TH)' },
  { value: 'hi-IN', label: 'हिन्दी (hi-IN)' },
  { value: 'lo-LA', label: 'ພາສາລາວ (lo-LA)' },
  { value: 'km-KH', label: 'ភាសាខ្មែរ (km-KH)' },
  { value: 'ar-SA', label: 'العربية (ar-SA)' },
] as const;

export type WidgetLanguagePreset = (typeof WIDGET_LANGUAGE_PRESETS)[number]['value'];
export type WidgetPosition = 'right' | 'left';

/** Displays widget embed readiness, release metadata, live snippet options, HubCore governance, and channel/CORS guidance. */
export function IntegrationPanel({
  configuration,
  hubCoreApi,
}: {
  configuration: StudioBotConfiguration;
  hubCoreApi?: HubCoreApi;
}) {
  const isPublished = configuration.bot.status === 'PUBLISHED' && Boolean(configuration.bot.publishedReleaseId);
  const [selectedLang, setSelectedLang] = React.useState<WidgetLanguagePreset>('auto');
  const [position, setPosition] = React.useState<WidgetPosition>('right');
  const [includeCustomerAttrs, setIncludeCustomerAttrs] = React.useState(false);
  const [copiedSnippet, setCopiedSnippet] = React.useState(false);

  const origin = typeof window === 'undefined' ? 'https://your-blueai-host.example' : window.location.origin;
  const langAttr = selectedLang === 'auto' ? '' : ` data-lang="${selectedLang}"`;
  const baseSnippet = `<script src="${origin}/widget.js" data-bot-key="${configuration.bot.publicKey}" data-primary-color="#1e4fd8"${langAttr} data-position="${position}" defer></script>`;
  const customerContextSnippet = [
    `<script src="${origin}/widget.js"`,
    `  data-bot-key="${configuration.bot.publicKey}"`,
    `  data-primary-color="#1e4fd8"`,
    ...(selectedLang === 'auto' ? [] : [`  data-lang="${selectedLang}"`]),
    `  data-position="${position}"`,
    `  data-customer-external-id="CUST-001"`,
    `  data-customer-name="Nguyễn Văn A"`,
    `  data-customer-email="khachhang@congty.vn"`,
    `  data-customer-phone="0901234567"`,
    `  data-customer-company="Công ty ABC"`,
    `  defer></script>`,
  ].join('\n');
  const snippet = includeCustomerAttrs ? customerContextSnippet : baseSnippet;

  const copy = async () => {
    await navigator.clipboard?.writeText?.(snippet);
    setCopiedSnippet(true);
    window.setTimeout(() => setCopiedSnippet(false), 2000);
  };

  return (
    <div className="mx-auto max-w-4xl space-y-5">
      <div className="rounded-3xl border border-slate-200 bg-white p-6 shadow-sm dark:border-slate-800 dark:bg-[#0B1324] sm:p-8">
        <div className="flex items-start gap-4">
          <div
            className={`flex h-12 w-12 shrink-0 items-center justify-center rounded-2xl ${
              isPublished
                ? 'bg-emerald-100 text-emerald-700 dark:bg-emerald-950 dark:text-emerald-300'
                : 'bg-amber-100 text-amber-700 dark:bg-amber-950 dark:text-amber-300'
            }`}
          >
            {isPublished ? <CheckCircle2 className="h-6 w-6" /> : <Rocket className="h-6 w-6" />}
          </div>
          <div>
            <h1 className="text-xl font-black">
              {isPublished ? 'Cấu hình BlueAI đã sẵn sàng để nhúng' : 'Phát hành cấu hình trước khi tích hợp'}
            </h1>
            <p className="mt-1 text-sm leading-6 text-slate-500">
              Mỗi phiên widget được ghim vào đúng release đã phát hành. Các thay đổi bản nháp sẽ không làm đổi cuộc hội thoại đang diễn ra.
            </p>
          </div>
        </div>
        <div className="mt-6 grid gap-3 sm:grid-cols-3">
          <InfoCard label="Public key" value={configuration.bot.publicKey} />
          <InfoCard label="Release" value={configuration.bot.publishedReleaseId || 'Chưa phát hành'} />
          <InfoCard label="Locale" value={configuration.bot.locale} />
        </div>
      </div>

      <div className={`rounded-3xl border border-slate-200 bg-white p-6 shadow-sm dark:border-slate-800 dark:bg-[#0B1324] sm:p-8 ${!isPublished ? 'opacity-60' : ''}`}>
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <Code2 className="h-5 w-5 text-cobalt-600" />
            <h2 className="text-base font-black">Mã nhúng website</h2>
          </div>
          <label className="inline-flex cursor-pointer items-center gap-2 text-xs font-bold text-slate-600 dark:text-slate-300">
            <input
              type="checkbox"
              checked={includeCustomerAttrs}
              onChange={event => setIncludeCustomerAttrs(event.target.checked)}
              className="h-3.5 w-3.5 rounded border-slate-300 text-cobalt-600"
            />
            Kèm thuộc tính định danh khách hàng (tuỳ chọn)
          </label>
        </div>
        <p className="mt-2 text-sm text-slate-500">
          Dán đoạn mã này trước thẻ đóng <code>&lt;/body&gt;</code>. Widget dùng Shadow DOM nên không xung đột CSS của trang chủ và tự động gửi kèm <code>sourceUrl</code> của trang đang xem.
        </p>

        <div className="mt-5 grid gap-4 sm:grid-cols-2">
          <label className="block">
            <span className={labelClass}>
              <Globe className="mr-1 inline h-3.5 w-3.5 text-cobalt-500" />
              Ngôn ngữ widget (data-lang)
            </span>
            <select
              aria-label="Ngôn ngữ widget (data-lang)"
              value={selectedLang}
              onChange={event => setSelectedLang(event.target.value as WidgetLanguagePreset)}
              className={inputClass}
            >
              {WIDGET_LANGUAGE_PRESETS.map(preset => (
                <option key={preset.value} value={preset.value}>
                  {preset.label}
                </option>
              ))}
            </select>
            <span className="mt-1.5 block text-[11px] text-slate-500">
              Chế độ <code>auto</code> tự nhận theo <code>&lt;html lang&gt;</code> hoặc trình duyệt; hỗ trợ đủ 18 ngôn ngữ của <code>vietnam.travel</code>.
            </span>
          </label>

          <div>
            <span className={labelClass}>Vị trí nút nổi (data-position)</span>
            <div className="grid grid-cols-2 gap-2" role="group" aria-label="Vị trí nút nổi widget">
              <button
                type="button"
                aria-pressed={position === 'right'}
                onClick={() => setPosition('right')}
                className={`rounded-xl border px-3 py-2 text-xs font-bold transition-colors ${
                  position === 'right'
                    ? 'border-cobalt-500 bg-cobalt-50 text-cobalt-700 dark:bg-cobalt-950 dark:text-cobalt-200'
                    : 'border-slate-200 bg-white text-slate-600 hover:border-slate-300 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-300'
                }`}
              >
                Góc phải (right)
              </button>
              <button
                type="button"
                aria-pressed={position === 'left'}
                onClick={() => setPosition('left')}
                className={`rounded-xl border px-3 py-2 text-xs font-bold transition-colors ${
                  position === 'left'
                    ? 'border-cobalt-500 bg-cobalt-50 text-cobalt-700 dark:bg-cobalt-950 dark:text-cobalt-200'
                    : 'border-slate-200 bg-white text-slate-600 hover:border-slate-300 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-300'
                }`}
              >
                Góc trái (left)
              </button>
            </div>
            <p className="mt-1.5 text-[11px] leading-4 text-slate-500">
              Chọn <code>data-position="left"</code> khi nhúng lên <code>vietnam.travel/esim/</code> để tránh đè nút dịch ngôn ngữ ở góc phải dưới.
            </p>
          </div>
        </div>

        <div className="relative mt-4 rounded-2xl bg-slate-950 p-4 pr-12 font-mono text-xs leading-6 text-cyan-200">
          <pre className="overflow-x-auto whitespace-pre-wrap break-all"><code data-testid="widget-embed-snippet">{snippet}</code></pre>
          <button
            type="button"
            onClick={() => void copy()}
            disabled={!isPublished}
            className="absolute right-3 top-3 rounded-lg bg-white/10 p-2 text-slate-300 hover:bg-white/20 hover:text-white disabled:opacity-40"
            title={copiedSnippet ? 'Đã sao chép mã nhúng' : 'Sao chép mã nhúng'}
            aria-label={copiedSnippet ? 'Đã sao chép mã nhúng' : 'Sao chép mã nhúng'}
          >
            {copiedSnippet ? <Check className="h-4 w-4 text-emerald-400" /> : <Copy className="h-4 w-4" />}
          </button>
        </div>

        <div className="mt-5 flex items-start gap-3 rounded-2xl bg-cobalt-50 p-4 text-sm text-cobalt-900 dark:bg-cobalt-950/50 dark:text-cobalt-100">
          <Sparkles className="mt-0.5 h-4 w-4 shrink-0" />
          <p>
            Có thể tuỳ chỉnh màu bằng <code>data-primary-color</code>, ngôn ngữ bằng <code>data-lang</code>, vị trí bằng <code>data-position</code> và truyền ngữ cảnh khách hàng qua <code>data-customer-*</code>.
            Token phiên được cấp ở runtime; URL và API Key của HubCore được bảo mật tuyệt đối trên máy chủ BlueAI, không xuất hiện trong mã nguồn trang.
          </p>
        </div>
      </div>

      <HubCoreConnectorView
        key={configuration.bot.id}
        botId={configuration.bot.id}
        botName={configuration.bot.name}
        isPublished={isPublished}
        api={hubCoreApi}
      />

      {/* CORS & Omnichannel guidance */}
      <div className="grid gap-5 md:grid-cols-2">
        <section className="rounded-3xl border border-slate-200 bg-white p-6 shadow-sm dark:border-slate-800 dark:bg-[#0B1324]">
          <div className="flex items-center gap-2">
            <ShieldCheck className="h-5 w-5 text-emerald-600" />
            <h2 className="text-base font-black">CORS Allowlist (APP_WIDGET_ALLOWED_ORIGINS)</h2>
          </div>
          <p className="mt-2 text-xs leading-5 text-slate-500">
            Khi nhúng widget lên domain ngoài (ví dụ <code>vietnam.travel</code> hoặc <code>bluesim.com.vn</code>), trình duyệt sẽ gửi preflight <code>OPTIONS</code> tới <code>/api/v1/widget/{'{publicKey}'}/sessions</code>. Hãy khai báo đầy đủ origin (không có dấu <code>/</code> cuối) trong biến môi trường backend <code>APP_WIDGET_ALLOWED_ORIGINS</code> để tránh lỗi <code>403 Invalid CORS request</code>.
          </p>
          <pre className="mt-3 overflow-x-auto rounded-xl bg-slate-950 p-3 font-mono text-[11px] leading-5 text-slate-100">
            APP_WIDGET_ALLOWED_ORIGINS=https://blueai.blueconnect.vn,https://vietnam.travel,https://embed.bluesim.com.vn,https://bluesim.com.vn
          </pre>
        </section>

        <section className="rounded-3xl border border-slate-200 bg-white p-6 shadow-sm dark:border-slate-800 dark:bg-[#0B1324]">
          <div className="flex items-center gap-2">
            <MessageSquare className="h-5 w-5 text-cobalt-600" />
            <h2 className="text-base font-black">Tích hợp Zalo OA / Telegram API</h2>
          </div>
          <p className="mt-2 text-xs leading-5 text-slate-500">
            Webhook trung gian của Zalo OA hoặc Telegram Bot gọi trực tiếp endpoint <code>POST /api/v1/ai/tasks/chat</code> bằng <strong>API key</strong> của bot (ở thẻ phía trên) qua header <code>Authorization: Bearer &lt;API_KEY&gt;</code>. Backend tự chuẩn hoá câu trả lời dạng văn bản thuần (không Markdown thô) để hiển thị sạch trên Zalo &amp; Telegram.
          </p>
          <pre className="mt-3 overflow-x-auto rounded-xl bg-slate-950 p-3 font-mono text-[11px] leading-5 text-cyan-200">
            {`POST /api/v1/ai/tasks/chat\nAuthorization: Bearer <API_KEY>\n{"userId":"zalo-user-1","conversationId":"zalo-conv-1","messageId":"msg-1","message":"Gói eSIM Nhật 7 ngày?"}`}
          </pre>
        </section>
      </div>
    </div>
  );
}

/** Compact metadata tile used in the widget integration summary card. */
export function InfoCard({ label, value }: { label: string; value: string }) {
  return (
    <div className="rounded-2xl border border-slate-200 bg-slate-50 p-4 dark:border-slate-700 dark:bg-slate-950">
      <p className="text-[10px] font-bold uppercase tracking-wider text-slate-400">{label}</p>
      <p className="mt-1 truncate text-sm font-black" title={value}>{value}</p>
    </div>
  );
}
