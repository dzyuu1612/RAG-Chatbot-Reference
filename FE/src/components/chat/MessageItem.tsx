import React from 'react';
import { ChatMessage, type MessageFeedbackRating } from '../../types';
import { blueAiApi } from '../../api/blueAiApi';
import { visibleMessageText } from './answerText';
import { renderPlainTextWithLtrIslands } from './bidiText';
import { useAppStore } from '../../store/useAppStore';
import { GroundedStatusBadge } from './GroundedStatusBadge';
import { ChatErrorNotice } from './ChatErrorNotice';
import { Copy, ThumbsUp, ThumbsDown, Check, User, Sparkles, Info, Layers, GitFork } from 'lucide-react';

interface MessageItemProps {
  message: ChatMessage;
  conversationId?: string;
}

const HTTPS_URL_PATTERN = /(https:\/\/[^\s<>'"،؛؟]+)/g;
const SKU_PATTERN = /\bBLU-ESIM-[A-Za-z0-9._-]+(?:\s+-[A-Za-z0-9._-]+)*/g;
const LINK_CLASS =
  'font-medium text-cobalt-600 underline decoration-cobalt-400/70 underline-offset-2 hover:text-cobalt-700 dark:text-cyan-400 dark:hover:text-cyan-300';

function splitTrailingUrlPunctuation(raw: string): { url: string; trailing: string } {
  let url = raw;
  let trailing = '';
  while (url.length > 'https://'.length) {
    const last = url[url.length - 1];
    if (/[.,;:!?]/.test(last)) {
      trailing = last + trailing;
      url = url.slice(0, -1);
    } else if (last === ')') {
      const opens = (url.match(/\(/g) || []).length;
      const closes = (url.match(/\)/g) || []).length;
      if (closes > opens) {
        trailing = last + trailing;
        url = url.slice(0, -1);
      } else {
        break;
      }
    } else {
      break;
    }
  }
  return { url, trailing };
}

function isValidHttpsUrl(candidate: string): boolean {
  try {
    return new URL(candidate).protocol === 'https:';
  } catch {
    return false;
  }
}

function linkifyHttpsText(text: string, keyPrefix: string): React.ReactNode {
  if (!text.includes('https://')) return text;
  const parts = text.split(HTTPS_URL_PATTERN);
  if (parts.length <= 1) return text;
  return parts.map((part, index) => {
    if (index % 2 === 1 && part.startsWith('https://')) {
      const { url, trailing } = splitTrailingUrlPunctuation(part);
      if (isValidHttpsUrl(url)) {
        return (
          <React.Fragment key={`${keyPrefix}-link-${index}`}>
            <a href={url} target="_blank" rel="noopener noreferrer" className={LINK_CLASS}>
              {url}
            </a>
            {trailing}
          </React.Fragment>
        );
      }
    }
    return part || null;
  });
}

function renderMessageText(text: string): React.ReactNode {
  const nodes = renderPlainTextWithLtrIslands(text);
  if (typeof nodes === 'string') {
    return linkifyHttpsText(nodes, 'ltr');
  }
  if (Array.isArray(nodes)) {
    return nodes.map((node, index) => {
      if (
        React.isValidElement<{ children?: React.ReactNode }>(node)
        && typeof node.props.children === 'string'
        && node.props.children.includes('https://')
      ) {
        return React.cloneElement(
          node,
          undefined,
          linkifyHttpsText(node.props.children, String(node.key ?? `bdi-${index}`)),
        );
      }
      if (typeof node === 'string' && node.includes('https://')) {
        return <React.Fragment key={`seg-${index}`}>{linkifyHttpsText(node, `seg-${index}`)}</React.Fragment>;
      }
      return node;
    });
  }
  return nodes;
}

function extractUniqueSkus(text: string): string[] {
  const matches = text.match(SKU_PATTERN);
  if (!matches) return [];
  const seen = new Set<string>();
  const skus: string[] = [];
  for (const raw of matches) {
    const normalized = raw.replace(/\s+-/g, '-').replace(/[.,;:!?)]+$/, '');
    if (normalized && !seen.has(normalized)) {
      seen.add(normalized);
      skus.push(normalized);
    }
  }
  return skus;
}

export const MessageItem: React.FC<MessageItemProps> = ({ message, conversationId }) => {
  const { showToast, sendMessage, submitMessageFeedback, sessions } = useAppStore();
  const [copied, setCopied] = React.useState(false);
  const [copiedSku, setCopiedSku] = React.useState<string | null>(null);
  const [feedback, setFeedback] = React.useState<MessageFeedbackRating | null>(message.feedback ?? null);
  const [isSubmittingFeedback, setIsSubmittingFeedback] = React.useState(false);

  React.useEffect(() => {
    setFeedback(message.feedback ?? null);
  }, [message.feedback, message.id]);

  const isUser = message.sender === 'user';
  const plainText = visibleMessageText(message);
  const skus = React.useMemo(
    () => (isUser || message.error ? [] : extractUniqueSkus(plainText)),
    [isUser, message.error, plainText],
  );

  const handleCopy = () => {
    navigator.clipboard?.writeText?.(plainText);
    setCopied(true);
    showToast('Đã sao chép nội dung tin nhắn', 'info');
    setTimeout(() => setCopied(false), 2000);
  };

  const handleCopySku = (sku: string) => {
    navigator.clipboard?.writeText?.(sku);
    setCopiedSku(sku);
    showToast(`Đã sao chép mã SKU ${sku}`, 'info');
    setTimeout(() => setCopiedSku(current => (current === sku ? null : current)), 2000);
  };

  const handleFeedback = async (type: MessageFeedbackRating) => {
    if (isSubmittingFeedback) return;
    const previous = feedback;
    const nextRating: MessageFeedbackRating | null = previous === type ? null : type;
    setFeedback(nextRating);

    const targetConversationId =
      conversationId || sessions?.find(session => session.messages?.some(item => item.id === message.id))?.conversationId;

    if (!targetConversationId) {
      if (nextRating === 'up') showToast('Cảm ơn bạn đã phản hồi câu trả lời hữu ích', 'info');
      else if (nextRating === 'down') showToast('Đã ghi nhận phản hồi để cải thiện', 'info');
      else showToast('Đã xoá đánh giá câu trả lời', 'info');
      return;
    }

    setIsSubmittingFeedback(true);
    try {
      if (typeof submitMessageFeedback === 'function') {
        const ok = await submitMessageFeedback(targetConversationId, message.id, nextRating);
        if (!ok) setFeedback(previous);
      } else {
        await blueAiApi.submitMessageFeedback(targetConversationId, message.id, nextRating);
        if (nextRating === 'up') showToast('Cảm ơn bạn đã phản hồi câu trả lời hữu ích', 'info');
        else if (nextRating === 'down') showToast('Đã ghi nhận phản hồi để cải thiện', 'info');
        else showToast('Đã xoá đánh giá câu trả lời', 'info');
      }
    } catch {
      setFeedback(previous);
      showToast('Không thể lưu phản hồi đánh giá.', 'warning');
    } finally {
      setIsSubmittingFeedback(false);
    }
  };

  if (isUser) {
    return (
      <div className="flex justify-end my-4 animate-in fade-in slide-in-from-bottom-2 duration-200">
        <div className="flex items-start gap-2.5 max-w-[82%] sm:max-w-[72%]">
          <div
            dir="auto"
            className="bidi-plaintext bg-cobalt-600 dark:bg-cobalt-600 text-white p-3.5 px-4 rounded-2xl rounded-tr-xs shadow-sm text-[14.5px] leading-relaxed whitespace-pre-wrap [overflow-wrap:anywhere]"
          >
            {renderPlainTextWithLtrIslands(message.content)}
          </div>
          <div className="w-8 h-8 rounded-full bg-slate-200 dark:bg-slate-700 flex items-center justify-center text-slate-600 dark:text-slate-200 shrink-0 text-xs font-semibold">
            <User className="w-4 h-4" />
          </div>
        </div>
      </div>
    );
  }

  return (
    <div className="flex items-start gap-3.5 my-6 animate-in fade-in duration-300">
      {/* Bot Avatar */}
      <div className="w-8 h-8 rounded-lg bg-cobalt-50 dark:bg-cobalt-950/80 border border-cobalt-200 dark:border-cobalt-800/80 flex items-center justify-center text-cobalt-600 dark:text-cobalt-400 shrink-0 shadow-2xs mt-1">
        <Sparkles className="w-4 h-4 text-cobalt-600 dark:text-cobalt-400" />
      </div>

      {/* Open Canvas Layout for Assistant */}
      <div className="flex-1 min-w-0 space-y-3">
        {/* Header line with Brand tag & Grounded Status */}
        <div dir="ltr" className="flex flex-wrap items-center gap-2">
          <span className="text-xs font-black text-slate-800 dark:text-slate-200 tracking-tight">
            blueAI
          </span>
          <span className="text-[11px] text-slate-400 dark:text-slate-500">• {message.timestamp}</span>
          
          {!message.error && message.confidence && message.confidence !== 'confirmed' && message.confidence !== 'context' && (
            <GroundedStatusBadge 
              confidence={message.confidence} 
            />
          )}
        </div>

        {/* The same plain text is displayed, copied and delivered to messaging apps. */}
        {message.error ? (
          <ChatErrorNotice error={message.error} content={message.content} />
        ) : (
          <div
            dir="auto"
            className="bidi-plaintext whitespace-pre-wrap [overflow-wrap:anywhere] text-[14.5px] leading-relaxed text-slate-800 dark:text-slate-200"
          >
            {renderMessageText(plainText)}
          </div>
        )}

        {!message.error && skus.length > 0 && (
          <div dir="ltr" className="flex flex-wrap items-center gap-1.5 pt-0.5" aria-label="Sao chép nhanh mã SKU">
            {skus.map(sku => {
              const isSkuCopied = copiedSku === sku;
              return (
                <button
                  key={sku}
                  type="button"
                  onClick={() => handleCopySku(sku)}
                  title={`Sao chép mã SKU ${sku}`}
                  aria-label={`Sao chép mã SKU ${sku}`}
                  className="inline-flex items-center gap-1.5 rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1 font-mono text-[11px] font-semibold text-slate-700 hover:border-cobalt-400 hover:bg-cobalt-50 hover:text-cobalt-700 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-200 dark:hover:border-cyan-600 dark:hover:text-cyan-300 transition-colors"
                >
                  {isSkuCopied ? <Check className="h-3 w-3 text-emerald-600" /> : <Copy className="h-3 w-3 text-slate-400" />}
                  <span>{sku}</span>
                  <span className="font-sans text-[10px] font-bold text-slate-400 dark:text-slate-500">
                    {isSkuCopied ? 'Đã chép' : 'Copy'}
                  </span>
                </button>
              );
            })}
          </div>
        )}

        {!message.error && message.confidence === 'dialog' && (
          <div className="flex items-start gap-2 p-3 rounded-xl bg-cobalt-50/50 dark:bg-cobalt-950/20 border border-cobalt-200/60 dark:border-cobalt-900/60 text-[12.5px] text-slate-600 dark:text-slate-300">
            <GitFork className="w-3.5 h-3.5 mt-0.5 shrink-0 text-cobalt-500" />
            <span>Nội dung theo kịch bản do quản trị viên cấu hình, không phải trích dẫn tài liệu KB.</span>
          </div>
        )}

        {/* Out-of-scope notice applies to Core, not configured Dialog replies. */}
        {!message.error && message.confidence === 'ungrounded' && (
          <div className="flex items-start gap-2 p-3 rounded-xl bg-slate-50 dark:bg-slate-900/60 border border-slate-200/80 dark:border-slate-800/80 text-[12.5px] text-slate-600 dark:text-slate-300">
            <Info className="w-3.5 h-3.5 mt-0.5 shrink-0 text-slate-400 dark:text-slate-500" />
            <span>
              Câu trả lời này không dựa trên tài liệu nào trong kho tri thức nội bộ. Nếu bạn cần câu trả lời có
              căn cứ, hãy đề nghị admin tải tài liệu liên quan lên mục <strong className="font-semibold">Tài liệu &amp; Tri thức RAG</strong>.
            </span>
          </div>
        )}

        {!message.error && message.contextSources && message.contextSources.length > 0 && (
          <div className="pt-1">
            <div className="flex flex-wrap items-center gap-2">
              <span className="inline-flex items-center gap-1 text-[11px] font-semibold uppercase tracking-wider text-slate-500 dark:text-slate-400">
                <Layers className="h-3 w-3" />
                {message.confidence === 'context_confirmation' ? 'Context đề xuất (chưa áp dụng):' : 'Context đã dùng:'}
              </span>
              {message.contextSources.map((source, index) => (
                <span
                  key={`${source.type}:${source.conversationId || source.memoryKey || source.title}:${index}`}
                  className="inline-flex max-w-[240px] items-center rounded-md border border-violet-200 bg-violet-50 px-2.5 py-1 text-xs font-medium text-violet-800 dark:border-violet-900/70 dark:bg-violet-950/30 dark:text-violet-200"
                  title={source.title}
                >
                  <span className="truncate">{source.title}</span>
                </span>
              ))}
            </div>
          </div>
        )}

        {/* Suggested Next Questions */}
        {!message.error && message.suggestedFollowUps && message.suggestedFollowUps.length > 0 && (
          <div className="p-3 rounded-xl bg-slate-50 dark:bg-slate-900/60 border border-slate-200/80 dark:border-slate-800/80 space-y-1.5 mt-3">
            <div className="text-[11.5px] font-semibold text-slate-500 dark:text-slate-400">Gợi ý tác vụ tiếp theo:</div>
            <div className="flex flex-wrap gap-2">
              {message.suggestedFollowUps.map((prompt, i) => (
                <button
                  key={i}
                  dir="auto"
                  onClick={() => {
                    sendMessage(prompt);
                  }}
                  className="bidi-plaintext text-xs px-3 py-1 rounded-lg bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 text-slate-700 dark:text-slate-200 hover:border-cobalt-400 hover:text-cobalt-600 dark:hover:text-cobalt-400 transition-colors text-start"
                >
                  <span aria-hidden="true" dir="ltr" className="bidi-isolate-ltr">→</span>{' '}
                  {renderPlainTextWithLtrIslands(prompt)}
                </button>
              ))}
            </div>
          </div>
        )}

        {/* Footer Actions */}
        {!message.error && <div className="flex items-center gap-1 pt-1 text-slate-400 dark:text-slate-500">
          <button
            onClick={handleCopy}
            title="Sao chép câu trả lời"
            className="p-1.5 rounded-md hover:bg-slate-100 dark:hover:bg-slate-800 hover:text-slate-700 dark:hover:text-slate-300 transition-colors text-xs flex items-center gap-1"
          >
            {copied ? <Check className="w-3.5 h-3.5 text-emerald-600" /> : <Copy className="w-3.5 h-3.5" />}
            <span>{copied ? 'Đã chép' : 'Sao chép'}</span>
          </button>

          <div className="h-3 w-px bg-slate-200 dark:bg-slate-800 mx-1" />

          <button
            type="button"
            onClick={() => void handleFeedback('up')}
            disabled={isSubmittingFeedback}
            aria-pressed={feedback === 'up'}
            title="Hữu ích"
            className={`p-1.5 rounded-md hover:bg-slate-100 dark:hover:bg-slate-800 transition-colors ${feedback === 'up' ? 'text-cobalt-600 font-bold' : 'hover:text-slate-700 dark:hover:text-slate-300'}`}
          >
            <ThumbsUp className="w-3.5 h-3.5" />
          </button>

          <button
            type="button"
            onClick={() => void handleFeedback('down')}
            disabled={isSubmittingFeedback}
            aria-pressed={feedback === 'down'}
            title="Chưa đúng"
            className={`p-1.5 rounded-md hover:bg-slate-100 dark:hover:bg-slate-800 transition-colors ${feedback === 'down' ? 'text-rose-600 font-bold' : 'hover:text-slate-700 dark:hover:text-slate-300'}`}
          >
            <ThumbsDown className="w-3.5 h-3.5" />
          </button>
        </div>}
      </div>
    </div>
  );
};
