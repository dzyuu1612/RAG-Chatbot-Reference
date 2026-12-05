export interface UserResponse {
  id: string;
  email: string;
  fullName: string;
  role: 'ADMIN' | 'USER';
  status: 'ACTIVE' | 'DISABLED';
  createdAt: string;
  passwordChangeRequired?: boolean;
}

export interface ChatQuota {
  limit: number;
  remaining: number;
  windowSeconds: number;
  resetsAt: string | null;
  resetAfterSeconds?: number;
}

export interface QuotaOverview {
  chat: ChatQuota;
  loginAttemptsPerMinute: number;
  defaultApiRequestsPerMinute: number;
  widgetMessagesPerWindowPerClient: number;
  widgetWindowSeconds: number;
  blockedRequestsOnThisInstance: number;
}

export interface TokenWindow {
  limit: number;
  used: number;
  reserved: number;
  uncertain: number;
  remaining: number;
  resetsAt: string | null;
  resetAfterSeconds: number;
}

export interface AiTokenQuota {
  enabled: boolean;
  serverTime: string;
  fiveHour: TokenWindow | null;
  weekly: TokenWindow | null;
}

export interface TemporaryPassword {
  temporaryPassword: string;
  expiresAt: string;
}

export interface AuthResponse {
  accessToken: string;
  refreshToken?: string;
  tokenType: string;
  expiresIn: number;
  user: UserResponse;
}

export interface LoginCredentials {
  email: string;
  password: string;
}

export interface ConversationResponse {
  id: string;
  title: string;
  contextMode: ConversationContextMode;
  createdAt: string;
  updatedAt: string;
}

export type ConversationContextMode = 'CURRENT_CONVERSATION' | 'LINKED_CONVERSATIONS' | 'RELEVANT_HISTORY';

export interface ConversationLinkResponse {
  id: string;
  sourceConversationId: string;
  sourceConversationTitle: string;
  sourceSnapshotAt: string;
  createdAt: string;
}

export interface ConversationContextSettingsResponse {
  mode: ConversationContextMode;
  links: ConversationLinkResponse[];
}

export type MemoryScope = 'USER' | 'CONVERSATION';
export type MemoryStatus = 'PROPOSED' | 'CONFIRMED' | 'REPLACED';

export interface UserMemoryResponse {
  key: string;
  content: string;
  scope: MemoryScope;
  status: MemoryStatus;
  conversationId?: string;
  sourceMessageId?: string;
  expiresAt?: string;
  replacedByMemoryKey?: string;
  createdAt: string;
  updatedAt: string;
}

export interface UpsertUserMemoryInput {
  content: string;
  scope?: MemoryScope;
  conversationId?: string;
  sourceMessageId?: string;
  expiresAt?: string;
  status?: Exclude<MemoryStatus, 'REPLACED'>;
  replacesMemoryKey?: string;
}

export type MessageFeedbackRating = 'up' | 'down';

export interface ConversationMessageResponse {
  id: string;
  role: 'USER' | 'ASSISTANT';
  content: string;
  createdAt: string;
  answerStatus?: 'ANSWERED' | 'NEEDS_DETAILS' | 'INSUFFICIENT_EVIDENCE' | 'SAFE_FALLBACK' | null;
  feedback?: MessageFeedbackRating | null;
  evidence?: (Pick<RagAnswerResponse, 'sources' | 'contextSources'> & {
    origin?: 'CORE' | 'DIALOG' | 'DIALOG_CONTEXT_CONFIRMATION' | null;
    feedback?: MessageFeedbackRating | null;
  }) | null;
}

export interface RagSourceResponse {
  documentId: string;
  filename: string;
  chunkId: string;
  score?: number;
  excerpt: string;
  sourceType?: string;
  approvalStatus?: string;
}

export interface ConversationContextSourceResponse {
  type: string;
  conversationId?: string;
  title: string;
  memoryKey?: string;
}

export interface RagAnswerResponse {
  userMessage: ConversationMessageResponse;
  assistantMessage: ConversationMessageResponse;
  sources: RagSourceResponse[];
  contextSources?: Array<{
    type: 'LINKED_CONVERSATION' | 'RELATED_HISTORY' | 'USER_MEMORY' | string;
    conversationId?: string;
    title: string;
    memoryKey?: string;
  }>;
}

export interface DocumentResponse {
  id: string;
  originalFilename: string;
  contentType: string;
  sizeBytes: number;
  requestedChunkSize: number;
  requestedChunkOverlap: number;
  status: 'PENDING_CHUNKING' | 'PROCESSING' | 'READY' | 'FAILED';
  producedChunkCount?: number;
  processingStartedAt?: string;
  processedAt?: string;
  failureReason?: string;
  createdAt: string;
  /** Only present on the upload response: false means the RAG worker could not be woken. */
  ingestionTriggered?: boolean;
}

export interface SystemMetricsResponse {
  totalUsers: number;
  totalConversations: number;
  totalMessages: number;
  totalDocuments: number;
  readyDocuments: number;
  pendingDocuments: number;
  failedDocuments: number;
  retrieverConfigured: boolean;
  llmConfigured: boolean;
  aiRuntimeReady?: boolean;
  aiRuntimeStatus?: 'READY' | 'NOT_CONFIGURED' | 'NOT_READY' | 'UNREACHABLE';
  llmModel?: string;
  generatedAt: string;
}

export interface GeminiUsageTotals {
  requests: number;
  promptTokens: number;
  completionTokens: number;
  totalTokens: number;
}

export interface GeminiUsageReport {
  last24Hours: GeminiUsageTotals;
  last7Days: GeminiUsageTotals;
  lifetime: GeminiUsageTotals;
  daily: Array<GeminiUsageTotals & { date: string }>;
  recent: Array<Omit<GeminiUsageTotals, 'requests'> & { id: string; model: string; recordedAt: string }>;
  generatedAt: string;
}

export interface GeminiUsageCost {
  inputUsd: number;
  outputUsd: number;
  totalUsd: number;
  unpricedRequests: number;
}

export interface GeminiUsageFilter {
  startDate: string;
  endDate: string;
  page: number;
  pageSize: number;
}

export interface GeminiUsageRangeReport extends GeminiUsageFilter {
  timezone: string;
  totals: { requests: number; cost: GeminiUsageCost };
  daily: Array<{ date: string; requests: number; cost: GeminiUsageCost }>;
  models: Array<{ model: string; requests: number; cost: GeminiUsageCost }>;
  recent: Array<{ id: string; model: string; recordedAt: string; cost: GeminiUsageCost }>;
  totalPages: number;
  generatedAt: string;
  pricingSource: string;
  pricingAsOf: string;
}
