import React from 'react';
import { Check, Copy, Eye, EyeOff, KeyRound, LoaderCircle, RefreshCw } from 'lucide-react';
import { blueAiApi, type StudioApiKeySettings } from '../../models/api/blueAiApi';
import { validApiRateLimit } from '../../models/studio/apiKeySettings';

interface Props {
  botId: string;
  releaseId?: string;
  limitOverride?: number;
  onLimitChange: (limit: number) => void;
}

export function ApiKeyPanel({ botId, releaseId, limitOverride, onLimitChange }: Props) {
  const initialLimit = React.useRef(limitOverride);
  const [settings, setSettings] = React.useState<StudioApiKeySettings>();
  const [revealedKey, setRevealedKey] = React.useState<string>();
  const [limit, setLimit] = React.useState(() => limitOverride === undefined ? '30' : Number.isFinite(limitOverride) ? String(limitOverride) : '');
  const [error, setError] = React.useState('');
  const [copied, setCopied] = React.useState(false);
  const [rotatedNotice, setRotatedNotice] = React.useState(false);
  const [loading, setLoading] = React.useState(true);
  const [revealing, setRevealing] = React.useState(false);
  const [rotating, setRotating] = React.useState(false);

  React.useEffect(() => {
    let active = true;
    setLoading(true);
    setRevealedKey(undefined);
    setCopied(false);
    setRotatedNotice(false);
    void blueAiApi.getStudioApiKey(botId).then(result => {
      if (!active) return;
      setSettings(result);
      if (initialLimit.current === undefined) setLimit(String(result.requestsPerMinute));
    }).catch(reason => {
      if (active) setError(reason instanceof Error ? reason.message : 'Không tải được cấu hình API key.');
    }).finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [botId, releaseId]);

  const copy = async () => {
    if (!settings?.published) return;
    setRevealing(true);
    try {
      let rawKey = revealedKey;
      if (!rawKey) {
        const revealed = await blueAiApi.getStudioApiKey(botId, { masked: false });
        rawKey = revealed.apiKey;
      }
      if (!rawKey) return;
      await navigator.clipboard.writeText(rawKey);
      setCopied(true);
      setError('');
    } catch (reason) {
      setError(reason instanceof Error && reason.message
        ? reason.message
        : 'Trình duyệt chưa cho phép sao chép. Hãy cấp quyền clipboard và thử lại.');
    } finally {
      setRevealing(false);
    }
  };

  const toggleReveal = async () => {
    if (!settings?.published) return;
    if (revealedKey) {
      setRevealedKey(undefined);
      return;
    }
    setRevealing(true);
    try {
      const revealed = await blueAiApi.getStudioApiKey(botId, { masked: false });
      if (revealed.apiKey) {
        setRevealedKey(revealed.apiKey);
        setError('');
      }
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : 'Không thể hiển thị API key.');
    } finally {
      setRevealing(false);
    }
  };

  const rotate = async () => {
    if (!settings?.published || rotating) return;
    setRotating(true);
    setCopied(false);
    try {
      const result = await blueAiApi.rotateStudioApiKey(botId);
      setSettings(result);
      setRevealedKey(result.apiKey);
      setRotatedNotice(true);
      setError('');
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : 'Không thể xoay vòng API key.');
    } finally {
      setRotating(false);
    }
  };

  const displayedKey = revealedKey || settings?.apiKeyMasked || settings?.apiKey || '';
  const invalid = !validApiRateLimit(Number(limit)) || limit === '';
  const origin = (import.meta.env.VITE_API_BASE_URL || (typeof window !== 'undefined' ? window.location.origin : '')).replace(/\/$/, '');
  const example = [
    `curl -X POST '${origin}/api/v1/ai/tasks/chat'`,
    "  -H 'Authorization: Bearer <API_KEY>'",
    "  -H 'Content-Type: application/json'",
    `  -d '{"userId":"customer-123","message":"Xin chào","conversationId":"chat-456","messageId":"msg-789"}'`,
  ].join(' \\\n');

  return <section className="rounded-2xl border border-slate-200 bg-white p-5 shadow-sm dark:border-slate-800 dark:bg-[#0B1324]" aria-label="API key và giới hạn truy cập">
    <div className="flex items-center gap-2"><KeyRound className="h-5 w-5 text-cobalt-600" /><h2 className="text-sm font-black">API key và giới hạn truy cập</h2>{(loading || revealing || rotating) && <LoaderCircle className="h-4 w-4 animate-spin" aria-label="Đang tải API key" />}</div>
    <p className="mt-2 text-xs leading-5 text-slate-500">API key mặc định được che khi hiển thị trên trình duyệt và chỉ tải bản đầy đủ khi bạn sao chép hoặc xoay vòng. Lưu key ở backend của hệ thống gọi.</p>
    <div className="mt-4 flex flex-wrap items-end gap-3">
      <label className="min-w-0 flex-1">
        <span className="mb-1.5 block text-xs font-bold">API key</span>
        <input
          aria-label="API key của bot"
          type="text"
          readOnly
          value={displayedKey}
          placeholder={loading ? 'Đang tải…' : 'Phát hành bot để tự tạo API key'}
          className="w-full rounded-xl border border-slate-200 bg-slate-50 px-3 py-2 font-mono text-sm dark:border-slate-700 dark:bg-slate-900"
          autoComplete="off"
          spellCheck={false}
        />
      </label>
      <button
        type="button"
        onClick={() => void toggleReveal()}
        disabled={!settings?.published || loading || revealing || rotating}
        className="inline-flex items-center gap-2 rounded-xl border border-slate-200 bg-white px-3.5 py-2 text-sm font-bold text-slate-700 hover:border-cobalt-300 disabled:opacity-50 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-200"
      >
        {revealedKey ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
        {revealedKey ? 'Ẩn key' : 'Hiện key'}
      </button>
      <button
        type="button"
        onClick={() => void copy()}
        disabled={!settings?.published || loading || revealing || rotating}
        className="inline-flex items-center gap-2 rounded-xl bg-cobalt-600 px-4 py-2 text-sm font-bold text-white disabled:opacity-50"
      >
        {copied ? <Check className="h-4 w-4" /> : <Copy className="h-4 w-4" />}
        {copied ? 'Đã sao chép' : 'Sao chép API key'}
      </button>
      <button
        type="button"
        onClick={() => void rotate()}
        disabled={!settings?.published || loading || revealing || rotating}
        className="inline-flex items-center gap-2 rounded-xl border border-amber-300 bg-amber-50 px-3.5 py-2 text-sm font-bold text-amber-800 hover:bg-amber-100 disabled:opacity-50 dark:border-amber-800 dark:bg-amber-950/40 dark:text-amber-200"
      >
        <RefreshCw className="h-4 w-4" />
        Xoay vòng key
      </button>
    </div>
    <div className="mt-4 max-w-sm"><label htmlFor="api-requests-per-minute" className="mb-1.5 block text-xs font-bold">Giới hạn request / phút / API key</label><input id="api-requests-per-minute" type="number" min={1} max={1000} step={1} value={limit} disabled={loading || !settings} aria-invalid={invalid} aria-describedby="api-rate-help" onChange={event => { setLimit(event.target.value); onLimitChange(event.target.value === '' ? Number.NaN : Number(event.target.value)); }} className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-900" /><p id="api-rate-help" className={`mt-1.5 text-xs ${invalid ? 'text-rose-600' : 'text-slate-500'}`}>{invalid ? 'Nhập số nguyên từ 1 đến 1.000.' : 'Lưu bản nháp, sau đó phát hành để áp dụng giới hạn mới.'}</p></div>
    {settings?.published && <p className="mt-2 text-xs text-slate-500">Đang áp dụng: <strong>{settings.publishedRequestsPerMinute} request/phút</strong>. API key được giữ nguyên khi phát hành lại.</p>}
    {rotatedNotice && <p role="status" className="mt-2 text-xs text-amber-700 dark:text-amber-300">Đã xoay vòng API key. Key cũ và các phiên liên kết đã bị thu hồi ngay lập tức.</p>}
    {copied && <p role="status" className="mt-2 text-xs text-emerald-600">Đã sao chép API key.</p>}
    {error && <p role="alert" className="mt-3 text-sm text-rose-600">{error}</p>}
    <details className="mt-4"><summary className="cursor-pointer text-xs font-bold text-cobalt-700 dark:text-cobalt-300">Xem request mẫu</summary><pre className="mt-3 overflow-x-auto rounded-xl bg-slate-950 p-4 text-xs leading-6 text-slate-100">{example}</pre><p className="mt-2 text-xs text-slate-500">Response trả về answer và các ID đã gửi. Vượt giới hạn nhận HTTP 429 cùng Retry-After.</p></details>
  </section>;
}
