import {describe, expect, it, vi} from 'vitest';
import {BlueAiApi} from './blueAiApi';

describe('document deletion API', () => {
  it('deletes only the selected document with bearer authentication and handles an empty 204 response', async () => {
    const fetchImpl = vi.fn(async () => new Response(null, {status:204}));
    const api = new BlueAiApi({accessToken:'qa-document-access',fetchImpl:fetchImpl as typeof fetch});
    await expect(api.deleteDocument('document/id ?')).resolves.toBeUndefined();
    const [path, options] = fetchImpl.mock.calls[0] as unknown as [string,RequestInit];
    expect(path).toBe('/api/v1/documents/document%2Fid%20%3F');
    expect(options.method).toBe('DELETE');
    expect(new Headers(options.headers).get('Authorization')).toBe('Bearer qa-document-access');
  });

  it.each([403,404,503])('preserves HTTP %i so the UI can handle permissions, concurrent deletion and retries', async status => {
    const fetchImpl = vi.fn(async () => new Response(JSON.stringify({code:'QA_DELETE_ERROR',message:'QA deletion rejected'}), {status}));
    const api = new BlueAiApi({accessToken:'qa-document-access',fetchImpl:fetchImpl as typeof fetch});
    await expect(api.deleteDocument('qa-document')).rejects.toMatchObject({status,code:'QA_DELETE_ERROR'});
    expect(fetchImpl).toHaveBeenCalledOnce();
  });

  it('retries a failed document via POST /api/v1/documents/{id}/retry with bearer authentication', async () => {
    const retriedDoc = {
      id: 'doc/1 ?',
      originalFilename: 'manual.pdf',
      contentType: 'application/pdf',
      sizeBytes: 1024,
      requestedChunkSize: 1000,
      requestedChunkOverlap: 150,
      status: 'PENDING_CHUNKING',
      createdAt: '2026-12-01T00:00:00Z',
    };
    const fetchImpl = vi.fn(async () => new Response(JSON.stringify(retriedDoc), {status: 200}));
    const api = new BlueAiApi({accessToken:'qa-document-access',fetchImpl:fetchImpl as typeof fetch});
    await expect(api.retryDocument('doc/1 ?')).resolves.toMatchObject({id: 'doc/1 ?', status: 'PENDING_CHUNKING'});
    const [path, options] = fetchImpl.mock.calls[0] as unknown as [string,RequestInit];
    expect(path).toBe('/api/v1/documents/doc%2F1%20%3F/retry');
    expect(options.method).toBe('POST');
    expect(new Headers(options.headers).get('Authorization')).toBe('Bearer qa-document-access');
  });
});
