import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';

const nginxConf = readFileSync(resolve('nginx.conf'), 'utf8');

describe('nginx widget rate-limit configuration', () => {
  it('routes 429 on both public widget locations to @widget_rate_limited with JSON, Retry-After, and CORS headers', () => {
    const sessionBlock = nginxConf.match(/location ~ \^\/api\/v1\/widget\/\[\^\/\]\+\/sessions\$\s*\{[\s\S]*?\}/)?.[0];
    const messageBlock = nginxConf.match(/location ~ \^\/api\/v1\/runtime\/sessions\/\[\^\/\]\+\/messages\$\s*\{[\s\S]*?\}/)?.[0];
    const handlerBlock = nginxConf.match(/location @widget_rate_limited\s*\{[\s\S]*?\}/)?.[0];

    expect(sessionBlock).toBeDefined();
    expect(messageBlock).toBeDefined();
    expect(handlerBlock).toBeDefined();

    for (const block of [sessionBlock!, messageBlock!]) {
      expect(block).toContain('limit_req_status 429;');
      expect(block).toContain('limit_conn_status 429;');
      expect(block).toContain('error_page 429 = @widget_rate_limited;');
    }

    expect(handlerBlock).toContain('default_type application/json;');
    expect(handlerBlock).toContain('add_header Retry-After 60 always;');
    expect(handlerBlock).toContain('add_header Access-Control-Allow-Origin * always;');
    expect(handlerBlock).toContain('add_header Access-Control-Expose-Headers "Retry-After" always;');
    expect(handlerBlock).toContain('"code":"RATE_LIMIT_EXCEEDED"');
  });
});
