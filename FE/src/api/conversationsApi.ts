import type {
  ConversationContextMode,
  ConversationContextSettingsResponse,
  ConversationLinkResponse,
  ConversationMessageResponse,
  ConversationResponse,
  MessageFeedbackRating,
  RagAnswerResponse,
  UpsertUserMemoryInput,
  UserMemoryResponse,
} from './apiTypes';
import type { BlueAiHttpClient } from './httpClient';

export function createConversationsApi(client: BlueAiHttpClient) {
  return {
    async createConversation(title: string): Promise<ConversationResponse> {
      return client.authorizedRequest<ConversationResponse>('/api/v1/conversations', {
        method: 'POST',
        body: JSON.stringify({ title }),
      });
    },

    async listConversations(): Promise<ConversationResponse[]> {
      return client.authorizedRequest<ConversationResponse[]>('/api/v1/conversations', { method: 'GET' });
    },

    async listMessages(conversationId: string): Promise<ConversationMessageResponse[]> {
      return client.authorizedRequest<ConversationMessageResponse[]>(
        `/api/v1/conversations/${encodeURIComponent(conversationId)}/messages?limit=100`,
        { method: 'GET' },
      );
    },

    async deleteConversation(conversationId: string): Promise<void> {
      return client.authorizedRequest<void>(
        `/api/v1/conversations/${encodeURIComponent(conversationId)}`,
        { method: 'DELETE' },
      );
    },

    async getConversationContext(conversationId: string): Promise<ConversationContextSettingsResponse> {
      return client.authorizedRequest<ConversationContextSettingsResponse>(
        `/api/v1/conversations/${encodeURIComponent(conversationId)}/context`,
        { method: 'GET' },
      );
    },

    async updateConversationContext(
      conversationId: string,
      mode: ConversationContextMode,
    ): Promise<ConversationContextSettingsResponse> {
      return client.authorizedRequest<ConversationContextSettingsResponse>(
        `/api/v1/conversations/${encodeURIComponent(conversationId)}/context`,
        { method: 'PUT', body: JSON.stringify({ mode }) },
      );
    },

    async createConversationLink(conversationId: string, sourceConversationId: string): Promise<ConversationLinkResponse> {
      return client.authorizedRequest<ConversationLinkResponse>(
        `/api/v1/conversations/${encodeURIComponent(conversationId)}/context-links`,
        { method: 'POST', body: JSON.stringify({ sourceConversationId }) },
      );
    },

    async refreshConversationLink(conversationId: string, linkId: string): Promise<ConversationLinkResponse> {
      return client.authorizedRequest<ConversationLinkResponse>(
        `/api/v1/conversations/${encodeURIComponent(conversationId)}/context-links/${encodeURIComponent(linkId)}/refresh`,
        { method: 'POST' },
      );
    },

    async deleteConversationLink(conversationId: string, linkId: string): Promise<void> {
      return client.authorizedRequest<void>(
        `/api/v1/conversations/${encodeURIComponent(conversationId)}/context-links/${encodeURIComponent(linkId)}`,
        { method: 'DELETE' },
      );
    },

    async listMemories(): Promise<UserMemoryResponse[]> {
      return client.authorizedRequest<UserMemoryResponse[]>('/api/v1/me/memories', { method: 'GET' });
    },

    async upsertMemory(memoryKey: string, input: UpsertUserMemoryInput): Promise<UserMemoryResponse> {
      return client.authorizedRequest<UserMemoryResponse>(
        `/api/v1/me/memories/${encodeURIComponent(memoryKey)}`,
        { method: 'PUT', body: JSON.stringify(input) },
      );
    },

    async deleteMemory(memoryKey: string): Promise<void> {
      return client.authorizedRequest<void>(
        `/api/v1/me/memories/${encodeURIComponent(memoryKey)}`,
        { method: 'DELETE' },
      );
    },

    async askQuestion(conversationId: string, question: string): Promise<RagAnswerResponse> {
      return client.authorizedRequest<RagAnswerResponse>(
        `/api/v1/conversations/${encodeURIComponent(conversationId)}/ask`,
        {
          method: 'POST',
          body: JSON.stringify({ question }),
        },
      );
    },

    async submitMessageFeedback(
      conversationId: string,
      messageId: string,
      rating: MessageFeedbackRating | null,
    ): Promise<ConversationMessageResponse> {
      return client.authorizedRequest<ConversationMessageResponse>(
        `/api/v1/conversations/${encodeURIComponent(conversationId)}/messages/${encodeURIComponent(messageId)}/feedback`,
        {
          method: 'POST',
          body: JSON.stringify({ rating }),
        },
      );
    },
  };
}
