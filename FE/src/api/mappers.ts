import type { ChatMessage, Citation } from '../types';
import type {
  ConversationMessageResponse,
  RagAnswerResponse,
  RagSourceResponse,
} from './apiTypes';

const LEAKED_CONTENT_BLOCKS = /^\s*\[?\s*\{\s*(['"])(?:type|text)\1\s*:/;
const TEXT_BLOCK_FIELD = /(['"])text\1\s*:\s*('(?:[^'\\]|\\.)*'|"(?:[^"\\]|\\.)*")/g;

function unquoteBlockText(value: string): string {
  return value
    .slice(1, -1)
    .replace(/\\n/g, '\n')
    .replace(/\\t/g, '\t')
    .replace(/\\r/g, '')
    .replace(/\\(['"\\])/g, '$1');
}

/**
 * Gemini answers with a list of content blocks. An older RAG build stringified that
 * list, so some stored answers look like
 * `[{'type': 'text', 'text': 'Xin chào', 'extras': {'signature': '...'}}]`.
 * Those rows stay in MySQL forever, so the UI unwraps them at render time instead of
 * showing raw JSON. Anything that is not such a payload is returned untouched.
 */
export function normalizeAssistantContent(raw: string): string {
  if (!raw || !LEAKED_CONTENT_BLOCKS.test(raw)) return raw;
  const matches = Array.from(raw.matchAll(TEXT_BLOCK_FIELD));
  if (matches.length === 0) return raw;
  const text = matches.map(match => unquoteBlockText(match[2])).join('').trim();
  return text || raw;
}

export function ragSourceToCitation(source: RagSourceResponse): Citation {
  const score = typeof source.score === 'number' ? ` • độ liên quan ${(source.score * 100).toFixed(1)}%` : '';
  const isEnterpriseSource = source.sourceType === 'ENTERPRISE_DOCUMENT';
  const isProduct = source.sourceType === 'PRODUCT_CATALOG';
  return {
    id: `${source.documentId}:${source.chunkId}`,
    sourceId: source.documentId,
    title: source.filename,
    section: isProduct ? `SKU ${source.chunkId}` : `Chunk ${source.chunkId}${score}`,
    version: source.sourceType === 'SYNTHETIC_DEMO'
      ? 'Dữ liệu demo'
      : isProduct ? 'Danh mục sản phẩm đã đồng bộ' : isEnterpriseSource ? 'Nguồn doanh nghiệp' : 'Nguồn RAG API',
    effectiveDate: source.approvalStatus === 'PENDING_OWNER_REVIEW' ? 'Chưa được phê duyệt' : 'Đã xác minh khi truy xuất',
    owner: source.sourceType === 'SYNTHETIC_DEMO'
      ? 'Bộ dữ liệu mẫu BlueAI'
      : isProduct ? 'Danh mục Bluecom' : isEnterpriseSource ? 'Kho tri thức do Admin cung cấp' : 'Kho tri thức BlueAI',
    scope: 'Theo quyền truy cập của tài khoản hiện tại',
    snippet: source.excerpt,
    status: source.approvalStatus === 'PENDING_OWNER_REVIEW' ? 'scope_mismatch' : 'valid',
  };
}

function resolveMessageFeedback(message: ConversationMessageResponse): ChatMessage['feedback'] | undefined {
  const value = message.feedback ?? message.evidence?.feedback;
  return value === 'up' || value === 'down' ? value : undefined;
}

export function conversationMessageToChatMessage(message: ConversationMessageResponse): ChatMessage {
  const hasKnownStatus = ['ANSWERED', 'NEEDS_DETAILS', 'INSUFFICIENT_EVIDENCE', 'SAFE_FALLBACK'].includes(message.answerStatus || '');
  if (message.role === 'ASSISTANT' && (message.evidence || hasKnownStatus)) {
    return ragAnswerToChatMessage({
      userMessage: message,
      assistantMessage: message,
      sources: message.evidence?.sources || [],
      contextSources: message.evidence?.contextSources,
    });
  }
  const createdAt = new Date(message.createdAt);
  const feedback = resolveMessageFeedback(message);
  return {
    id: message.id,
    sender: message.role === 'USER' ? 'user' : 'assistant',
    content: message.role === 'USER' ? message.content : normalizeAssistantContent(message.content),
    timestamp: Number.isNaN(createdAt.getTime()) ? '' : createdAt.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }),
    ...(feedback ? { feedback } : {}),
    // Legacy messages did not persist evidence. Never invent provenance for them.
  };
}

export function ragAnswerToChatMessage(response: RagAnswerResponse): ChatMessage {
  const citations = (response.sources || []).map(ragSourceToCitation);
  const contextSources = response.contextSources || [];
  const hasUnapprovedSource = citations.some(citation => citation.status === 'scope_mismatch');
  const createdAt = new Date(response.assistantMessage.createdAt);
  const origin = response.assistantMessage.evidence?.origin;
  const isDialog = origin === 'DIALOG' || origin === 'DIALOG_CONTEXT_CONFIRMATION';
  const answerStatus = response.assistantMessage.answerStatus;
  const feedback = resolveMessageFeedback(response.assistantMessage);
  if (answerStatus === 'SAFE_FALLBACK' || answerStatus === 'NEEDS_DETAILS') {
    return {
      id: response.assistantMessage.id,
      sender: 'assistant',
      content: normalizeAssistantContent(response.assistantMessage.content),
      timestamp: Number.isNaN(createdAt.getTime()) ? '' : createdAt.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }),
      ...(feedback ? { feedback } : {}),
      ...(answerStatus === 'SAFE_FALLBACK' ? { error: { category: 'service' as const } } : {}),
    };
  }
  return {
    id: response.assistantMessage.id,
    sender: 'assistant',
    content: normalizeAssistantContent(response.assistantMessage.content),
    timestamp: Number.isNaN(createdAt.getTime())
      ? new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
      : createdAt.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }),
    // Only an explicit knowledge gap gets the insufficient-evidence badge.
    // Legacy source-less answers keep their existing neutral provenance.
    confidence: answerStatus === 'INSUFFICIENT_EVIDENCE' ? 'danger'
      : origin === 'DIALOG_CONTEXT_CONFIRMATION' ? 'context_confirmation'
      : origin === 'DIALOG' ? 'dialog'
      : citations.length === 0
      ? contextSources.length > 0 ? 'context' : 'ungrounded'
      : hasUnapprovedSource ? 'inferred' : 'confirmed',
    ...(feedback ? { feedback } : {}),
    citations,
    contextSources,
    toolsUsed: isDialog ? ['Dialog_Runtime']
      : citations.length > 0 ? ['RAG_Retrieval_API', 'LLM_Chat_API'] : ['LLM_Chat_API'],
  };
}
