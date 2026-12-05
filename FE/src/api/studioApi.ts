import type { BlueAiHttpClient } from './httpClient';
import type {
  StudioApiKeySettings,
  StudioBotConfiguration,
  StudioBotSessionDetail,
  StudioBotSessionSummary,
  StudioBotSummary,
  StudioCustomization,
  StudioPreviewContext,
  StudioPreviewHistoryMessage,
  StudioPublishResponse,
  StudioRuntimeResponse,
} from './studioTypes';

export function createStudioApi(client: BlueAiHttpClient) {
  return {
    async listStudioBots(): Promise<StudioBotSummary[]> {
      return client.authorizedRequest<StudioBotSummary[]>('/api/v1/studio/bots', { method: 'GET' });
    },

    async createStudioBot(details: {
      name: string;
      description?: string;
      locale?: string;
      timezone?: string;
      includeStarterTemplate?: boolean;
      template?: 'STARTER' | 'SALES_DEMO' | 'RAG_DIALOG_DEMO';
    }): Promise<StudioBotConfiguration> {
      return client.authorizedRequest<StudioBotConfiguration>('/api/v1/studio/bots', {
        method: 'POST',
        body: JSON.stringify(details),
      });
    },

    async getStudioBot(botId: string): Promise<StudioBotConfiguration> {
      return client.authorizedRequest<StudioBotConfiguration>(
        `/api/v1/studio/bots/${encodeURIComponent(botId)}`,
        { method: 'GET' },
      );
    },

    async getActiveStudioBot(): Promise<StudioBotConfiguration> {
      return client.authorizedRequest<StudioBotConfiguration>('/api/v1/studio/bots/active', { method: 'GET' });
    },

    async saveStudioBotConfiguration(
      botId: string,
      configuration: Omit<StudioBotConfiguration, 'bot'> & {
        expectedRevision: number;
        name: string;
        description: string;
        locale: string;
        timezone: string;
        blueAiCoreEnabled?: boolean;
        dialogEnabled?: boolean;
        widgetDocumentIds?: string[];
        customInstructions?: string;
        customization?: StudioCustomization;
      },
    ): Promise<StudioBotConfiguration> {
      return client.authorizedRequest<StudioBotConfiguration>(
        `/api/v1/studio/bots/${encodeURIComponent(botId)}/configuration`,
        { method: 'PUT', body: JSON.stringify(configuration) },
      );
    },

    async previewStudioBot(
      botId: string,
      message: string,
      context?: StudioPreviewContext,
      options: { conversationId?: string; history?: StudioPreviewHistoryMessage[] } = {},
    ): Promise<StudioRuntimeResponse> {
      return client.authorizedRequest<StudioRuntimeResponse>(
        `/api/v1/studio/bots/${encodeURIComponent(botId)}/preview`,
        { method: 'POST', body: JSON.stringify({ message, context, ...options }) },
      );
    },

    async publishStudioBot(botId: string): Promise<StudioPublishResponse> {
      return client.authorizedRequest<StudioPublishResponse>(
        `/api/v1/studio/bots/${encodeURIComponent(botId)}/publish`,
        { method: 'POST' },
      );
    },

    async getStudioApiKey(botId: string): Promise<StudioApiKeySettings> {
      return client.authorizedRequest<StudioApiKeySettings>(
        `/api/v1/studio/bots/${encodeURIComponent(botId)}/api-key`,
        { method: 'GET' },
      );
    },

    async saveStudioApiKeySettings(botId: string, requestsPerMinute: number): Promise<StudioApiKeySettings> {
      return client.authorizedRequest<StudioApiKeySettings>(
        `/api/v1/studio/bots/${encodeURIComponent(botId)}/api-key-settings`,
        { method: 'PUT', body: JSON.stringify({ requestsPerMinute }) },
      );
    },

    async activateStudioBot(botId: string): Promise<StudioBotConfiguration> {
      return client.authorizedRequest<StudioBotConfiguration>(
        `/api/v1/studio/bots/${encodeURIComponent(botId)}/activate`,
        { method: 'POST' },
      );
    },

    async listBotSessions(botId: string, limit?: number): Promise<StudioBotSessionSummary[]> {
      const query = limit ? `?limit=${encodeURIComponent(String(limit))}` : '';
      return client.authorizedRequest<StudioBotSessionSummary[]>(
        `/api/v1/studio/bots/${encodeURIComponent(botId)}/sessions${query}`,
        { method: 'GET' },
      );
    },

    async getBotSessionDetail(botId: string, sessionId: string): Promise<StudioBotSessionDetail> {
      return client.authorizedRequest<StudioBotSessionDetail>(
        `/api/v1/studio/bots/${encodeURIComponent(botId)}/sessions/${encodeURIComponent(sessionId)}`,
        { method: 'GET' },
      );
    },
  };
}
