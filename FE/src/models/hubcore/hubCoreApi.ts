import { blueAiApi } from '../api/blueAiApi';
import type { BlueAiHttpClient } from '../api/httpClient';
import type {
  HubCoreConfigView,
  HubCoreTestPreviewRequest,
  HubCoreTestPreviewResponse,
  UpdateHubCoreConfigRequest,
} from './hubCoreTypes';

function getDefaultHttpClient(): BlueAiHttpClient {
  return (blueAiApi as unknown as { client: BlueAiHttpClient }).client;
}

/**
 * Creates the HubCore Studio connector & data governance API client.
 * Uses the singleton authenticated `BlueAiHttpClient` by default while allowing
 * unit tests to inject a mock `BlueAiHttpClient`.
 */
export function createHubCoreApi(client: BlueAiHttpClient = getDefaultHttpClient()) {
  return {
    async getHubCoreConfig(botId: string): Promise<HubCoreConfigView> {
      return client.authorizedRequest<HubCoreConfigView>(
        `/api/v1/studio/bots/${encodeURIComponent(botId)}/hubcore`,
        { method: 'GET' },
      );
    },

    async saveHubCoreConfig(
      botId: string,
      payload: UpdateHubCoreConfigRequest,
    ): Promise<HubCoreConfigView> {
      return client.authorizedRequest<HubCoreConfigView>(
        `/api/v1/studio/bots/${encodeURIComponent(botId)}/hubcore`,
        {
          method: 'PUT',
          body: JSON.stringify(payload),
        },
      );
    },

    async testHubCorePreview(
      botId: string,
      payload: HubCoreTestPreviewRequest,
    ): Promise<HubCoreTestPreviewResponse> {
      return client.authorizedRequest<HubCoreTestPreviewResponse>(
        `/api/v1/studio/bots/${encodeURIComponent(botId)}/hubcore/test-preview`,
        {
          method: 'POST',
          body: JSON.stringify(payload),
        },
      );
    },
  };
}

export type HubCoreApi = ReturnType<typeof createHubCoreApi>;

export const hubCoreApi: HubCoreApi = createHubCoreApi();
