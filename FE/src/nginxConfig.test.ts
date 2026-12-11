import { existsSync, readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';

const nginxConf = readFileSync(resolve('nginx.conf'), 'utf8');
const securityHeadersConf = readFileSync(resolve('security-headers.conf'), 'utf8');
const indexHtml = readFileSync(resolve('index.html'), 'utf8');
const entrypointScriptPath = resolve('docker-entrypoint.d/15-configure-real-ip.sh');
const dockerfile = readFileSync(resolve('Dockerfile'), 'utf8');

describe('nginx edge security, CSP, real-IP, and rate-limit configuration', () => {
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
    expect(handlerBlock).toContain('add_header Access-Control-Allow-Methods "POST, OPTIONS" always;');
    expect(handlerBlock).toContain('add_header Access-Control-Allow-Headers "Content-Type, X-Widget-Token" always;');
    expect(handlerBlock).toContain('add_header Access-Control-Expose-Headers "Retry-After" always;');
    expect(handlerBlock).toContain('"code":"RATE_LIMIT_EXCEEDED"');
  });

  it('blocks /actuator and /api/v1/internal at the edge and preserves /widget.js cache headers', () => {
    expect(nginxConf).toMatch(/location\s*=\s*\/actuator\s*\{\s*return 404;\s*\}/);
    expect(nginxConf).toMatch(/location\s*\^~\s*\/actuator\/\s*\{\s*return 404;\s*\}/);
    expect(nginxConf).toMatch(/location\s*=\s*\/api\/v1\/internal\s*\{\s*return 404;\s*\}/);
    expect(nginxConf).toMatch(/location\s*\^~\s*\/api\/v1\/internal\/\s*\{\s*return 404;\s*\}/);
    const widgetJsBlock = nginxConf.match(/location\s*=\s*\/widget\.js\s*\{[\s\S]*?\}/)?.[0];
    expect(widgetJsBlock).toBeDefined();
    expect(widgetJsBlock).toContain('add_header Cache-Control "public, max-age=300, stale-while-revalidate=3600";');
  });

  it('preserves X-Forwarded-Proto safely via $edge_proto across all proxy_pass locations', () => {
    expect(nginxConf).toMatch(/map\s+\$http_x_forwarded_proto\s+\$edge_proto\s*\{[\s\S]*?\$scheme;/);
    expect(nginxConf).not.toContain('proxy_set_header X-Forwarded-Proto $scheme;');

    const proxyLocations = nginxConf.match(/location\s+[^{]+\{[\s\S]*?proxy_pass\s+http:\/\/blueai_backend;[\s\S]*?\}/g) ?? [];
    expect(proxyLocations.length).toBeGreaterThanOrEqual(10);
    for (const block of proxyLocations) {
      expect(block).toContain('proxy_set_header X-Forwarded-Proto $edge_proto;');
      expect(block).toContain('proxy_set_header X-Forwarded-For $remote_addr;');
    }
  });

  it('places auth, customer embed, external customer, and AI inference rate-limit locations before general /api/', () => {
    const generalApiIndex = nginxConf.indexOf('location /api/ {');
    expect(generalApiIndex).toBeGreaterThan(0);

    expect(nginxConf).toContain('limit_req_zone $embed_rate_limit_key zone=embed_collect_requests:10m rate=15r/m;');
    expect(nginxConf).toContain('limit_req_zone $embed_rate_limit_key zone=embed_read_requests:10m rate=60r/m;');
    expect(nginxConf).toContain('limit_req_zone $external_api_rate_limit_key zone=external_customer_requests:10m rate=60r/m;');
    expect(nginxConf).toContain('limit_req_zone $external_api_rate_limit_key zone=ai_inference_requests:10m rate=30r/m;');

    const authMutationIndex = nginxConf.indexOf('location ~ ^/api/v1/auth/(register|(browser/)?password/change)$');
    const embedCollectIndex = nginxConf.indexOf('location ~ ^/api/v1/embed/customers/[^/]+/collect$');
    const embedReadIndex = nginxConf.indexOf('location ~ ^/api/v1/embed/customers/[^/]+/(config|profile)$');
    const externalCustomerIndex = nginxConf.indexOf('location ~ ^/api/v1/external/customers(/.*)?$');
    const aiInferenceIndex = nginxConf.indexOf('location ~ ^/api/v1/(published/chat|ai/tasks(/.*)?)$');

    for (const idx of [authMutationIndex, embedCollectIndex, embedReadIndex, externalCustomerIndex, aiInferenceIndex]) {
      expect(idx).toBeGreaterThan(0);
      expect(idx).toBeLessThan(generalApiIndex);
    }

    const embedCollectBlock = nginxConf.match(/location ~ \^\/api\/v1\/embed\/customers\/\[\^\/\]\+\/collect\$\s*\{[\s\S]*?\}/)?.[0];
    const embedReadBlock = nginxConf.match(/location ~ \^\/api\/v1\/embed\/customers\/\[\^\/\]\+\/\(config\|profile\)\$\s*\{[\s\S]*?\}/)?.[0];
    const embedHandlerBlock = nginxConf.match(/location @embed_rate_limited\s*\{[\s\S]*?\}/)?.[0];
    const aiInferenceBlock = nginxConf.match(/location ~ \^\/api\/v1\/\(published\/chat\|ai\/tasks\(\/\.\*\)\?\)\$\s*\{[\s\S]*?\}/)?.[0];

    expect(embedCollectBlock).toContain('limit_req zone=embed_collect_requests burst=5 nodelay;');
    expect(embedCollectBlock).toContain('error_page 429 = @embed_rate_limited;');
    expect(embedReadBlock).toContain('limit_req zone=embed_read_requests burst=15 nodelay;');
    expect(embedReadBlock).toContain('error_page 429 = @embed_rate_limited;');
    expect(embedHandlerBlock).toContain('X-Embed-Viewer-Token');
    expect(aiInferenceBlock).toContain('limit_req zone=ai_inference_requests burst=10 nodelay;');
    expect(aiInferenceBlock).toContain('limit_conn ai_inference_connections');
  });

  it('removes inline scripts from index.html in favor of /theme-init.js and enforces Permissions-Policy and COOP headers', () => {
    expect(existsSync(resolve('public/theme-init.js'))).toBe(true);
    expect(indexHtml).toContain('<script src="/theme-init.js"></script>');

    const scriptTags = [...indexHtml.matchAll(/<script\b([^>]*)>([\s\S]*?)<\/script>/gi)];
    expect(scriptTags.length).toBeGreaterThanOrEqual(2);
    for (const [, attrs, body] of scriptTags) {
      expect(attrs).toMatch(/\bsrc=/i);
      expect(body.trim()).toBe('');
    }

    expect(securityHeadersConf).toContain("script-src 'self'");
    expect(securityHeadersConf).not.toContain("'unsafe-inline' 'unsafe-eval'");
    expect(securityHeadersConf).toContain('add_header Permissions-Policy');
    expect(securityHeadersConf).toContain('add_header Cross-Origin-Opener-Policy same-origin always;');
  });

  it('installs executable 15-configure-real-ip.sh entrypoint rejecting wildcard /0 CIDRs', () => {
    expect(existsSync(entrypointScriptPath)).toBe(true);
    const entrypointScript = readFileSync(entrypointScriptPath, 'utf8');
    expect(entrypointScript).not.toContain('\r');
    expect(entrypointScript).toContain('NGINX_TRUSTED_PROXY_CIDRS');
    expect(entrypointScript).toContain('0.0.0.0/0');
    expect(entrypointScript).toContain('::/0');
    expect(entrypointScript).toContain('real_ip_header X-Forwarded-For;');
    expect(entrypointScript).toContain('real_ip_recursive on;');
    expect(dockerfile).toContain('15-configure-real-ip.sh');
    expect(dockerfile).toContain('chmod +x /docker-entrypoint.d/15-configure-real-ip.sh');
  });
});
