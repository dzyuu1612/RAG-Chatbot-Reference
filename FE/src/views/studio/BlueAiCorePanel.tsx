import React from 'react';
import { FileMinus } from 'lucide-react';
import { blueAiApi, type DocumentResponse, type StudioBotConfiguration, type StudioCustomization } from '../../models/api/blueAiApi';
import { Button } from '../ui/Button';
import { errorMessage, inputClass, labelClass } from './StudioPrimitives';

export interface WidgetKnowledgeSelectorProps {
  botId: string;
  documentsVersion: number;
  selected: string[];
  onChange: (ids: string[]) => void;
}

/** Multi-select checkbox list of READY documents scoped to the public widget. */
export function WidgetKnowledgeSelector({ botId, documentsVersion, selected, onChange }: WidgetKnowledgeSelectorProps) {
  const [documents, setDocuments] = React.useState<DocumentResponse[] | null>(null);
  const [loadError, setLoadError] = React.useState('');
  const heading = React.useRef<HTMLHeadingElement>(null);

  React.useEffect(() => {
    let active = true;
    setLoadError('');
    blueAiApi.listDocuments()
      .then(items => { if (active) setDocuments(items.filter(item => item.status === 'READY')); })
      .catch(error => { if (active) setLoadError(errorMessage(error)); });
    return () => { active = false; };
  }, [botId, documentsVersion]);

  const availableSelection = documents === null
    ? selected
    : selected.filter(id => documents.some(document => document.id === id));

  return (
    <section className="rounded-2xl border border-slate-200 bg-white p-4 shadow-sm dark:border-slate-800 dark:bg-[#0B1324]">
      <h2 ref={heading} tabIndex={-1} className="text-sm font-black">Tài liệu RAG công khai cho widget</h2>
      <p className="mt-1 text-xs text-slate-500">
        Chỉ chọn tài liệu được phép chia sẻ cho khách truy cập website. Widget chỉ dùng tài liệu đã chọn và lịch sử phiên của khách. Lưu và phát hành lại để áp dụng; phiên đang mở tiếp tục dùng bản phát hành cũ.
      </p>
      {loadError && <p role="alert" className="mt-2 text-xs text-red-600">{loadError}</p>}
      <div className="mt-3 max-h-52 space-y-2 overflow-auto">
        {documents?.map(document => (
          <label key={document.id} className="flex items-center gap-2 text-sm">
            <input
              type="checkbox"
              checked={selected.includes(document.id)}
              onChange={event => onChange(event.target.checked ? [...selected, document.id] : selected.filter(id => id !== document.id))}
            />
            {document.originalFilename}
          </label>
        ))}
      </div>
      {documents?.length === 0 && (
        <p className="mt-2 text-xs text-slate-500">Chưa có tài liệu READY. Thêm tài liệu tại Tài liệu &amp; Tri thức RAG trước.</p>
      )}
      {availableSelection.length < selected.length && (
        <Button
          type="button"
          variant="outline"
          className="mt-3 h-auto min-h-11 max-w-full whitespace-normal py-2 text-left focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-cobalt-500 motion-reduce:transition-none motion-reduce:active:scale-100"
          onClick={() => {
            onChange(availableSelection);
            heading.current?.focus({ preventScroll: true });
          }}
        >
          <FileMinus className="h-4 w-4 shrink-0" aria-hidden="true" />
          <span>Bỏ tài liệu không còn khả dụng</span>
        </Button>
      )}
      {selected.length === 0 && (
        <p className="mt-2 text-xs text-amber-700">Chưa chọn nguồn công khai; widget sẽ trả thông báo chưa đủ thông tin khi cần RAG.</p>
      )}
    </section>
  );
}

export interface BlueAiCorePanelProps {
  configuration: StudioBotConfiguration;
  documentsVersion: number;
  onChange: (bot: StudioBotConfiguration['bot']) => void;
  onCustomizationChange: (customization: StudioCustomization) => void;
}

/** Configuration panel for BlueAI Core mode, widget knowledge, persona, and policies. */
export function BlueAiCorePanel({
  configuration,
  documentsVersion,
  onChange,
  onCustomizationChange,
}: BlueAiCorePanelProps) {
  const enabled = configuration.bot.blueAiCoreEnabled !== false;
  const update = (patch: Partial<StudioBotConfiguration['bot']>) => onChange({ ...configuration.bot, ...patch });
  const customization = configuration.customization || configuration.bot.customization || {};
  const updateCustomization = (patch: Partial<StudioCustomization>) => onCustomizationChange({ ...customization, ...patch });

  return (
    <div className="mx-auto max-w-4xl space-y-4">
      <div className="flex items-center justify-between rounded-2xl border border-slate-200 bg-white px-4 py-3 shadow-sm dark:border-slate-800 dark:bg-[#0B1324]">
        <div>
          <h1 className="text-base font-black">Cấu hình BlueAI chính</h1>
          <p className="mt-0.5 text-xs text-slate-500">
            Chọn RAG + Dialog, chỉ RAG hoặc chỉ Dialog. Chế độ được áp dụng cho chat và widget sau khi lưu, phát hành.
          </p>
        </div>
        <label className="min-w-48">
          <span className={labelClass}>Chế độ trợ lý</span>
          <select
            aria-label="Chế độ trợ lý"
            value={enabled ? (configuration.bot.dialogEnabled !== false ? 'hybrid' : 'rag') : 'dialog'}
            onChange={event => update({
              blueAiCoreEnabled: event.target.value !== 'dialog',
              dialogEnabled: event.target.value !== 'rag',
            })}
            className={inputClass}
          >
            <option value="hybrid">RAG + Dialog</option>
            <option value="rag">Chỉ RAG</option>
            <option value="dialog">Chỉ Dialog</option>
          </select>
        </label>
      </div>

      <WidgetKnowledgeSelector
        botId={configuration.bot.id}
        documentsVersion={documentsVersion}
        selected={configuration.bot.widgetDocumentIds || []}
        onChange={widgetDocumentIds => update({ widgetDocumentIds })}
      />

      <section className="rounded-2xl border border-slate-200 bg-white p-4 shadow-sm dark:border-slate-800 dark:bg-[#0B1324]">
        <h2 className="text-sm font-black">Danh tính và phong cách</h2>
        <div className="mt-3 grid gap-3 md:grid-cols-2">
          <label>
            <span className={labelClass}>Vai trò / cách xưng hô</span>
            <input
              value={customization.identityRole || ''}
              onChange={event => updateCustomization({ identityRole: event.target.value })}
              className={inputClass}
              placeholder="Trợ lý CSKH, xưng mình – bạn"
            />
          </label>
          <label>
            <span className={labelClass}>Preset văn phong</span>
            <select
              value={customization.tonePreset || 'professional'}
              onChange={event => updateCustomization({ tonePreset: event.target.value })}
              className={inputClass}
            >
              <option value="professional">Chuyên nghiệp</option>
              <option value="friendly">Thân thiện</option>
              <option value="concise">Ngắn gọn</option>
              <option value="formal">Trang trọng</option>
            </select>
          </label>
          <label>
            <span className={labelClass}>Độ dài</span>
            <select
              value={customization.answerLength || 'balanced'}
              onChange={event => updateCustomization({ answerLength: event.target.value })}
              className={inputClass}
            >
              <option value="short">Ngắn</option>
              <option value="balanced">Cân bằng</option>
              <option value="detailed">Chi tiết</option>
            </select>
          </label>
          <label>
            <span className={labelClass}>Cấu trúc trả lời</span>
            <select
              value={customization.responseStructure || 'direct'}
              onChange={event => updateCustomization({ responseStructure: event.target.value })}
              className={inputClass}
            >
              <option value="direct">Trả lời trực tiếp</option>
              <option value="steps">Theo bước</option>
              <option value="summary_then_detail">Tóm tắt rồi chi tiết</option>
            </select>
          </label>
        </div>
      </section>

      <section className="rounded-2xl border border-slate-200 bg-white p-4 shadow-sm dark:border-slate-800 dark:bg-[#0B1324]">
        <h2 className="text-sm font-black">Chính sách trả lời</h2>
        <div className="mt-3 grid gap-3 md:grid-cols-2">
          <label>
            <span className={labelClass}>Mức chủ động / hỏi lại</span>
            <select
              value={customization.proactivity || 'ask_when_needed'}
              onChange={event => updateCustomization({ proactivity: event.target.value })}
              className={inputClass}
            >
              <option value="low">Ít chủ động</option>
              <option value="ask_when_needed">Hỏi lại khi cần</option>
              <option value="proactive">Chủ động gợi ý</option>
            </select>
          </label>
          <label>
            <span className={labelClass}>Dẫn nguồn</span>
            <select
              value={customization.citationPolicy || 'always_when_available'}
              onChange={event => updateCustomization({ citationPolicy: event.target.value })}
              className={inputClass}
            >
              <option value="always_when_available">Luôn dẫn nguồn khi có</option>
              <option value="when_factual">Dẫn nguồn cho thông tin thực tế</option>
            </select>
          </label>
          <label>
            <span className={labelClass}>Khi không có nguồn</span>
            <select
              value={customization.noSourcePolicy || 'say_not_found'}
              onChange={event => updateCustomization({ noSourcePolicy: event.target.value })}
              className={inputClass}
            >
              <option value="say_not_found">Nói rõ chưa tìm thấy</option>
              <option value="ask_clarification">Hỏi lại để làm rõ</option>
              <option value="escalate">Chuyển hỗ trợ</option>
            </select>
          </label>
          <label>
            <span className={labelClass}>Định hướng phản hồi (tùy chọn)</span>
            <input
              value={customization.responseProfile || ''}
              onChange={event => updateCustomization({ responseProfile: event.target.value })}
              className={inputClass}
              placeholder="Ví dụ: Hướng dẫn từng bước, hỏi lại khi thiếu thông tin"
              maxLength={120}
              aria-describedby="response-guidance-help"
            />
            <span id="response-guidance-help" className="mt-1 block text-xs leading-5 text-slate-500">
              Mô tả ngắn cách AI/RAG nên trả lời, tối đa 120 ký tự.
            </span>
          </label>
        </div>
      </section>

      <section className="rounded-2xl border border-slate-200 bg-white p-4 shadow-sm dark:border-slate-800 dark:bg-[#0B1324]">
        <h2 className="text-sm font-black">Thuật ngữ và xử lý ngoại lệ</h2>
        <div className="mt-3 grid gap-3 md:grid-cols-2">
          <label>
            <span className={labelClass}>Thuật ngữ ưu tiên</span>
            <textarea
              value={customization.preferredTerms || ''}
              onChange={event => updateCustomization({ preferredTerms: event.target.value })}
              rows={2}
              className={`${inputClass} resize-y`}
              placeholder="eSIM, mã QR, ..."
            />
          </label>
          <label>
            <span className={labelClass}>Từ / cụm từ cấm</span>
            <textarea
              value={customization.forbiddenTerms || ''}
              onChange={event => updateCustomization({ forbiddenTerms: event.target.value })}
              rows={2}
              className={`${inputClass} resize-y`}
              placeholder="Mỗi cụm từ cách nhau bằng dấu phẩy"
            />
          </label>
          <label>
            <span className={labelClass}>Fallback</span>
            <textarea
              value={customization.fallbackMessage || ''}
              onChange={event => updateCustomization({ fallbackMessage: event.target.value })}
              rows={2}
              className={`${inputClass} resize-y`}
            />
          </label>
          <label>
            <span className={labelClass}>Escalation</span>
            <textarea
              value={customization.escalationMessage || ''}
              onChange={event => updateCustomization({ escalationMessage: event.target.value })}
              rows={2}
              className={`${inputClass} resize-y`}
            />
          </label>
        </div>
        <label className="mt-3 block">
          <span className={labelClass}>Chỉ dẫn bổ sung</span>
          <textarea
            value={configuration.bot.customInstructions || ''}
            onChange={event => update({ customInstructions: event.target.value })}
            rows={3}
            maxLength={2000}
            disabled={!enabled}
            className={`${inputClass} resize-y leading-6 disabled:cursor-not-allowed disabled:opacity-50`}
            placeholder="Quy tắc nghiệp vụ ngắn gọn, áp dụng sau guardrails hệ thống"
          />
        </label>
      </section>
    </div>
  );
}

/** Reusable feature card for BlueAI Core capability highlights. */
export function CoreFeature({
  icon: Icon,
  title,
  description,
}: {
  icon: React.ComponentType<{ className?: string }>;
  title: string;
  description: string;
}) {
  return (
    <div className="rounded-2xl border border-slate-200 bg-white p-5 shadow-sm dark:border-slate-800 dark:bg-[#0B1324]">
      <Icon className="h-5 w-5 text-cobalt-600" />
      <h2 className="mt-3 text-sm font-black">{title}</h2>
      <p className="mt-1 text-xs leading-5 text-slate-500">{description}</p>
    </div>
  );
}
