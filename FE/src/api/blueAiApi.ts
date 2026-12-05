import { createAdminApi } from './adminApi';
import type {
  AiTokenQuota,
  ChatQuota,
  ConversationContextMode,
  ConversationContextSettingsResponse,
  ConversationLinkResponse,
  ConversationMessageResponse,
  ConversationResponse,
  DocumentResponse,
  GeminiUsageFilter,
  GeminiUsageRangeReport,
  LoginCredentials,
  MessageFeedbackRating,
  QuotaOverview,
  RagAnswerResponse,
  SystemMetricsResponse,
  TemporaryPassword,
  UpsertUserMemoryInput,
  UserMemoryResponse,
  UserResponse,
} from './apiTypes';
import { createAuthApi } from './authApi';
import { createConversationsApi } from './conversationsApi';
import { createDocumentsApi } from './documentsApi';
import { BlueAiHttpClient, type BlueAiApiOptions } from './httpClient';
import { createStudioApi } from './studioApi';
import type {
  StudioApiKeySettings,
  StudioBotConfiguration,
  StudioBotSessionDetail,
  StudioBotSessionSummary,
  StudioBotSummary,
  StudioPreviewContext,
  StudioPreviewHistoryMessage,
  StudioPublishResponse,
  StudioRuntimeResponse,
} from './studioTypes';

export * from './apiTypes';
export * from './studioTypes';
export { BlueAiApiError, type BlueAiApiOptions } from './httpClient';
export {
  normalizeAssistantContent,
  ragSourceToCitation,
  conversationMessageToChatMessage,
  ragAnswerToChatMessage,
} from './mappers';

type AdminApi = ReturnType<typeof createAdminApi>;
type StudioApi = ReturnType<typeof createStudioApi>;

/**
 * Facade preserving the public BlueAiApi surface while delegating to domain modules.
 */
export class BlueAiApi {
  private readonly client: BlueAiHttpClient;
  private readonly auth: ReturnType<typeof createAuthApi>;
  private readonly conversations: ReturnType<typeof createConversationsApi>;
  private readonly documents: ReturnType<typeof createDocumentsApi>;
  private readonly studio: StudioApi;
  private readonly admin: AdminApi;

  constructor(private readonly options: BlueAiApiOptions = {}) {
    this.client = new BlueAiHttpClient(options);
    this.auth = createAuthApi(this.client);
    this.conversations = createConversationsApi(this.client);
    this.documents = createDocumentsApi(this.client);
    this.studio = createStudioApi(this.client);
    this.admin = createAdminApi(this.client);
  }

  hasSession(): boolean { return this.client.hasSession(); }
  onSessionCleared(listener: () => void): () => void { return this.client.onSessionCleared(listener); }
  onQuotaChanged(listener: (retryAfterSeconds?: number) => void): () => void { return this.client.onQuotaChanged(listener); }
  clearSession(): void { this.client.clearSession(); }

  getChatQuota(): Promise<ChatQuota> { return this.admin.getChatQuota(); }
  getAiTokenQuota(): Promise<AiTokenQuota> { return this.admin.getAiTokenQuota(); }
  getQuotaOverview(): Promise<QuotaOverview> { return this.admin.getQuotaOverview(); }

  changeMyPassword(newPassword: string, currentPassword?: string): Promise<void> {
    return this.auth.changeMyPassword(newPassword, currentPassword);
  }
  login(credentials: LoginCredentials): Promise<UserResponse> { return this.auth.login(credentials); }
  getCurrentUser(): Promise<UserResponse> { return this.auth.getCurrentUser(); }
  logout(): Promise<void> { return this.auth.logout(); }

  createConversation(title: string): Promise<ConversationResponse> { return this.conversations.createConversation(title); }
  listConversations(): Promise<ConversationResponse[]> { return this.conversations.listConversations(); }
  listMessages(conversationId: string): Promise<ConversationMessageResponse[]> { return this.conversations.listMessages(conversationId); }
  deleteConversation(conversationId: string): Promise<void> { return this.conversations.deleteConversation(conversationId); }
  getConversationContext(conversationId: string): Promise<ConversationContextSettingsResponse> {
    return this.conversations.getConversationContext(conversationId);
  }
  updateConversationContext(conversationId: string, mode: ConversationContextMode): Promise<ConversationContextSettingsResponse> {
    return this.conversations.updateConversationContext(conversationId, mode);
  }
  createConversationLink(conversationId: string, sourceConversationId: string): Promise<ConversationLinkResponse> {
    return this.conversations.createConversationLink(conversationId, sourceConversationId);
  }
  refreshConversationLink(conversationId: string, linkId: string): Promise<ConversationLinkResponse> {
    return this.conversations.refreshConversationLink(conversationId, linkId);
  }
  deleteConversationLink(conversationId: string, linkId: string): Promise<void> {
    return this.conversations.deleteConversationLink(conversationId, linkId);
  }
  listMemories(): Promise<UserMemoryResponse[]> { return this.conversations.listMemories(); }
  upsertMemory(memoryKey: string, input: UpsertUserMemoryInput): Promise<UserMemoryResponse> {
    return this.conversations.upsertMemory(memoryKey, input);
  }
  deleteMemory(memoryKey: string): Promise<void> { return this.conversations.deleteMemory(memoryKey); }
  askQuestion(conversationId: string, question: string): Promise<RagAnswerResponse> {
    return this.conversations.askQuestion(conversationId, question);
  }
  submitMessageFeedback(
    conversationId: string,
    messageId: string,
    rating: MessageFeedbackRating | null,
  ): Promise<ConversationMessageResponse> {
    return this.conversations.submitMessageFeedback(conversationId, messageId, rating);
  }

  listDocuments(): Promise<DocumentResponse[]> { return this.documents.listDocuments(); }
  deleteDocument(documentId: string): Promise<void> { return this.documents.deleteDocument(documentId); }
  retryDocument(documentId: string): Promise<DocumentResponse> { return this.documents.retryDocument(documentId); }
  uploadDocument(file: File): Promise<DocumentResponse> { return this.documents.uploadDocument(file); }

  getSystemMetrics(): Promise<SystemMetricsResponse> { return this.admin.getSystemMetrics(); }
  getGeminiUsage(filters: GeminiUsageFilter): Promise<GeminiUsageRangeReport> { return this.admin.getGeminiUsage(filters); }

  listStudioBots(): Promise<StudioBotSummary[]> { return this.studio.listStudioBots(); }
  createStudioBot(details: Parameters<StudioApi['createStudioBot']>[0]): Promise<StudioBotConfiguration> {
    return this.studio.createStudioBot(details);
  }
  getStudioBot(botId: string): Promise<StudioBotConfiguration> { return this.studio.getStudioBot(botId); }
  getActiveStudioBot(): Promise<StudioBotConfiguration> { return this.studio.getActiveStudioBot(); }
  saveStudioBotConfiguration(
    botId: string,
    configuration: Parameters<StudioApi['saveStudioBotConfiguration']>[1],
  ): Promise<StudioBotConfiguration> {
    return this.studio.saveStudioBotConfiguration(botId, configuration);
  }
  previewStudioBot(
    botId: string,
    message: string,
    context?: StudioPreviewContext,
    options: { conversationId?: string; history?: StudioPreviewHistoryMessage[] } = {},
  ): Promise<StudioRuntimeResponse> {
    return this.studio.previewStudioBot(botId, message, context, options);
  }
  publishStudioBot(botId: string): Promise<StudioPublishResponse> { return this.studio.publishStudioBot(botId); }
  getStudioApiKey(botId: string): Promise<StudioApiKeySettings> { return this.studio.getStudioApiKey(botId); }
  saveStudioApiKeySettings(botId: string, requestsPerMinute: number): Promise<StudioApiKeySettings> {
    return this.studio.saveStudioApiKeySettings(botId, requestsPerMinute);
  }
  activateStudioBot(botId: string): Promise<StudioBotConfiguration> { return this.studio.activateStudioBot(botId); }
  listBotSessions(botId: string, limit?: number): Promise<StudioBotSessionSummary[]> {
    return this.studio.listBotSessions(botId, limit);
  }
  getBotSessionDetail(botId: string, sessionId: string): Promise<StudioBotSessionDetail> {
    return this.studio.getBotSessionDetail(botId, sessionId);
  }

  listManagedUsers(): Promise<UserResponse[]> { return this.admin.listManagedUsers(); }
  createManagedUser(details: Parameters<AdminApi['createManagedUser']>[0]): Promise<UserResponse> {
    return this.admin.createManagedUser(details);
  }
  updateManagedUserStatus(userId: string, status: 'ACTIVE' | 'DISABLED'): Promise<UserResponse> {
    return this.admin.updateManagedUserStatus(userId, status);
  }
  resetManagedUserPassword(userId: string, currentPassword: string): Promise<TemporaryPassword> {
    return this.admin.resetManagedUserPassword(userId, currentPassword);
  }
  deleteManagedUser(userId: string): Promise<UserResponse> { return this.admin.deleteManagedUser(userId); }
}

export const blueAiApi = new BlueAiApi({
  baseUrl: import.meta.env.VITE_API_BASE_URL,
});
