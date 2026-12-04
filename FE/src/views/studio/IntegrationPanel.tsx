import React from 'react';
import { CheckCircle2, Code2, Copy, Rocket, Sparkles } from 'lucide-react';
import type { StudioBotConfiguration } from '../../models/api/blueAiApi';
import type { HubCoreApi } from '../../models/hubcore/hubCoreApi';
import { HubCoreConnectorView } from '../hubcore/HubCoreConnectorView';

/** Displays widget embed readiness, release metadata, copyable script snippet, and HubCore data governance. */
export function IntegrationPanel({
  configuration,
  hubCoreApi,
}: {
  configuration: StudioBotConfiguration;
  hubCoreApi?: HubCoreApi;
}) {
  const isPublished = configuration.bot.status === 'PUBLISHED' && Boolean(configuration.bot.publishedReleaseId);
  const origin = typeof window === 'undefined' ? 'https://your-blueai-host.example' : window.location.origin;
  const [includeCustomerAttrs, setIncludeCustomerAttrs] = React.useState(false);

  const baseSnippet = `<script src="${origin}/widget.js" data-bot-key="${configuration.bot.publicKey}" data-primary-color="#1e4fd8" defer></script>`;
  const customerContextSnippet = [
    `<script src="${origin}/widget.js"`,
    `  data-bot-key="${configuration.bot.publicKey}"`,
    `  data-primary-color="#1e4fd8"`,
    `  data-customer-external-id="CUST-001"`,
    `  data-customer-name="Nguyễn Văn A"`,
    `  data-customer-email="khachhang@congty.vn"`,
    `  data-customer-phone="0901234567"`,
    `  data-customer-company="Công ty ABC"`,
    `  defer></script>`,
  ].join('\n');

  const activeSnippet = includeCustomerAttrs ? customerContextSnippet : baseSnippet;
  const copy = async () => { await navigator.clipboard.writeText(activeSnippet); };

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
        <div className="relative mt-4 rounded-2xl bg-slate-950 p-4 pr-12 font-mono text-xs leading-6 text-cyan-200">
          <pre className="overflow-x-auto whitespace-pre-wrap break-all"><code>{activeSnippet}</code></pre>
          <button
            type="button"
            onClick={() => void copy()}
            disabled={!isPublished}
            className="absolute right-3 top-3 rounded-lg bg-white/10 p-2 text-slate-300 hover:bg-white/20 hover:text-white disabled:opacity-40"
            title="Sao chép mã nhúng"
          >
            <Copy className="h-4 w-4" />
          </button>
        </div>
        <div className="mt-5 flex items-start gap-3 rounded-2xl bg-cobalt-50 p-4 text-sm text-cobalt-900 dark:bg-cobalt-950/50 dark:text-cobalt-100">
          <Sparkles className="mt-0.5 h-4 w-4 shrink-0" />
          <p>
            Có thể tuỳ chỉnh màu bằng <code>data-primary-color</code> và truyền ngữ cảnh khách hàng qua <code>data-customer-*</code>.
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
