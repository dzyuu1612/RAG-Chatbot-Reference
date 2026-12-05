import type { DocumentResponse } from './apiTypes';
import { BlueAiApiError, type BlueAiHttpClient } from './httpClient';

export function createDocumentsApi(client: BlueAiHttpClient) {
  return {
    async listDocuments(): Promise<DocumentResponse[]> {
      return client.authorizedRequest<DocumentResponse[]>('/api/v1/documents', { method: 'GET' });
    },

    async deleteDocument(documentId: string): Promise<void> {
      return client.authorizedRequest<void>(`/api/v1/documents/${encodeURIComponent(documentId)}`, { method: 'DELETE' });
    },

    async retryDocument(documentId: string): Promise<DocumentResponse> {
      return client.authorizedRequest<DocumentResponse>(`/api/v1/documents/${encodeURIComponent(documentId)}/retry`, { method: 'POST' });
    },

    async uploadDocument(file: File): Promise<DocumentResponse> {
      // UX guard only: Java still validates the actual streamed bytes and format.
      if (file.size === 0) {
        throw new BlueAiApiError('Tài liệu đang rỗng. Vui lòng chọn tệp có nội dung.', 400, 'EMPTY_FILE');
      }
      if (file.size > 20 * 1024 * 1024) {
        throw new BlueAiApiError('Tài liệu vượt giới hạn 20 MiB. Vui lòng chọn tệp nhỏ hơn.', 413, 'FILE_TOO_LARGE');
      }
      if (!/\.(pdf|docx|csv|txt|md)$/i.test(file.name)) {
        throw new BlueAiApiError('Chỉ hỗ trợ PDF, DOCX, CSV, TXT hoặc Markdown.', 400, 'UNSUPPORTED_FILE_TYPE');
      }
      const body = new FormData();
      body.append('file', file);
      return client.authorizedRequest<DocumentResponse>('/api/v1/documents', { method: 'POST', body });
    },
  };
}
