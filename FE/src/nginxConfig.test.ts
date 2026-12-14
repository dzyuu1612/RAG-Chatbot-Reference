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

  it('places auth, customer embed, external customer, CEP published chat, and AI inference rate-limit locations before general /api/', () => {
    const generalApiIndex = nginxConf.indexOf('location /api/ {');
    expect(generalApiIndex).toBeGreaterThan(0);

    expect(nginxConf).toContain('limit_req_zone $embed_rate_limit_key zone=embed_collect_requests:10m rate=15r/m;');
    expect(nginxConf).toContain('limit_req_zone $embed_rate_limit_key zone=embed_read_requests:10m rate=60r/m;');
    expect(nginxConf).toContain('limit_req_zone $external_api_rate_limit_key zone=external_customer_requests:10m rate=60r/m;');
    expect(nginxConf).toContain('limit_req_zone $external_api_rate_limit_key zone=published_bot_chat_requests:10m rate=600r/m;');
    expect(nginxConf).toContain('limit_conn_zone $binary_remote_addr zone=published_bot_chat_connections:10m;');
    expect(nginxConf).toContain('limit_req_zone $external_api_rate_limit_key zone=ai_inference_requests:10m rate=30r/m;');

    const authMutationIndex = nginxConf.indexOf('location ~ ^/api/v1/auth/(register|(browser/)?password/change)$');
    const embedCollectIndex = nginxConf.indexOf('location ~ ^/api/v1/embed/customers/[^/]+/collect$');
    const embedReadIndex = nginxConf.indexOf('location ~ ^/api/v1/embed/customers/[^/]+/(config|profile)$');
    const externalCustomerIndex = nginxConf.indexOf('location ~ ^/api/v1/external/customers(/.*)?$');
    const publishedChatIndex = nginxConf.indexOf('location ~ ^/api/v1/(published/chat|ai/tasks/chat)$');
    const aiInferenceIndex = nginxConf.indexOf('location ~ ^/api/v1/ai/tasks(/.*)?$');
    const internalChatIndex = nginxConf.indexOf('location ~ ^/api/v1/(conversations/[^/]+/ask|studio/bots/[^/]+/preview)$');

    for (const idx of [
      authMutationIndex,
      embedCollectIndex,
      embedReadIndex,
      externalCustomerIndex,
      publishedChatIndex,
      aiInferenceIndex,
      internalChatIndex,
    ]) {
      expect(idx).toBeGreaterThan(0);
      expect(idx).toBeLessThan(generalApiIndex);
    }
    expect(publishedChatIndex).toBeLessThan(aiInferenceIndex);

    const embedCollectBlock = nginxConf.match(/location ~ \^\/api\/v1\/embed\/customers\/\[\^\/\]\+\/collect\$\s*\{[\s\S]*?\}/)?.[0];
    const embedReadBlock = nginxConf.match(/location ~ \^\/api\/v1\/embed\/customers\/\[\^\/\]\+\/\(config\|profile\)\$\s*\{[\s\S]*?\}/)?.[0];
    const embedHandlerBlock = nginxConf.match(/location @embed_rate_limited\s*\{[\s\S]*?\}/)?.[0];
    const publishedChatBlock = nginxConf.match(/location ~ \^\/api\/v1\/\(published\/chat\|ai\/tasks\/chat\)\$\s*\{[\s\S]*?\}/)?.[0];
    const aiInferenceBlock = nginxConf.match(/location ~ \^\/api\/v1\/ai\/tasks\(\/\.\*\)\?\$\s*\{[\s\S]*?\}/)?.[0];

    expect(embedCollectBlock).toContain('limit_req zone=embed_collect_requests burst=5 nodelay;');
    expect(embedCollectBlock).toContain('error_page 429 = @embed_rate_limited;');
    expect(embedReadBlock).toContain('limit_req zone=embed_read_requests burst=15 nodelay;');
    expect(embedReadBlock).toContain('error_page 429 = @embed_rate_limited;');
    expect(embedHandlerBlock).toContain('X-Embed-Viewer-Token');
    expect(publishedChatBlock).toContain('limit_req zone=published_bot_chat_requests burst=60 nodelay;');
    expect(publishedChatBlock).toContain('limit_conn published_bot_chat_connections 60;');
    expect(publishedChatBlock).toContain('client_max_body_size 128k;');
    expect(publishedChatBlock).toContain('proxy_read_timeout 150s;');
    expect(aiInferenceBlock).toContain('limit_req zone=ai_inference_requests burst=10 nodelay;');
    expect(aiInferenceBlock).toContain('limit_conn ai_inference_connections 10;');
    expect(aiInferenceBlock).toContain('proxy_read_timeout 150s;');
  });

  it('caps OPTIONS preflight floods separately while preserving non-OPTIONS quotas across all proxied API locations', () => {
    expect(nginxConf).toMatch(/map\s+\$request_method\s+\$options_rate_limit_key\s*\{[\s\S]*?default\s+"";[\s\S]*?OPTIONS\s+\$binary_remote_addr;[\s\S]*?\}/);
    expect(nginxConf).toContain('limit_req_zone $options_rate_limit_key zone=options_preflight_requests:10m rate=180r/m;');

    for (const mapVar of ['$widget_rate_limit_key', '$login_rate_limit_key', '$embed_rate_limit_key', '$external_api_rate_limit_key']) {
      expect(nginxConf).toMatch(new RegExp(`map\\s+\\$request_method\\s+\\${mapVar}\\s*\\{[\\s\\S]*?OPTIONS\\s+"";[\\s\\S]*?\\}`));
    }

    const proxyLocations = nginxConf.match(/location\s+[^{]+\{[\s\S]*?proxy_pass\s+http:\/\/blueai_backend;[\s\S]*?\}/g) ?? [];
    expect(proxyLocations.length).toBeGreaterThanOrEqual(15);
    for (const block of proxyLocations) {
      expect(block).toContain('limit_req zone=options_preflight_requests burst=40 nodelay;');
    }
  });

  it('enforces Slowloris timeouts at server level and isolates 150s proxy_read_timeout to AI inference locations', () => {
    const serverPrefix = nginxConf.slice(nginxConf.indexOf('server {'), nginxConf.indexOf('location = /actuator'));
    for (const directive of [
      'client_header_timeout 10s;',
      'client_body_timeout 15s;',
      'send_timeout 15s;',
      'keepalive_timeout 30s;',
      'proxy_connect_timeout 5s;',
      'proxy_send_timeout 15s;',
      'proxy_read_timeout 30s;',
    ]) {
      expect(serverPrefix).toContain(directive);
    }
    expect(serverPrefix).not.toContain('proxy_read_timeout 150s;');

    const proxyLocations = nginxConf.match(/location\s+[^{]+\{[\s\S]*?proxy_pass\s+http:\/\/blueai_backend;[\s\S]*?\}/g) ?? [];
    const longReadLocations = proxyLocations.filter(block => block.includes('proxy_read_timeout 150s;'));
    expect(longReadLocations).toHaveLength(4);
    expect(longReadLocations.some(b => b.includes('^/api/v1/(published/chat|ai/tasks/chat)$'))).toBe(true);
    expect(longReadLocations.some(b => b.includes('^/api/v1/ai/tasks(/.*)?$'))).toBe(true);
    expect(longReadLocations.some(b => b.includes('^/api/v1/runtime/sessions/[^/]+/messages$'))).toBe(true);
    expect(longReadLocations.some(b => b.includes('^/api/v1/(conversations/[^/]+/ask|studio/bots/[^/]+/preview)$'))).toBe(true);
  });

  it('covers feedback, documents, login limit_conn, internal chat, /api/ default limit, and small JSON body limits', () => {
    expect(nginxConf).toContain('limit_req_zone $widget_rate_limit_key zone=widget_feedback_requests:10m rate=30r/m;');
    expect(nginxConf).toContain('limit_req_zone $api_rate_limit_key zone=document_upload_requests:10m rate=15r/m;');
    expect(nginxConf).toContain('limit_conn_zone $binary_remote_addr zone=document_upload_connections:10m;');
    expect(nginxConf).toContain('limit_req_zone $api_rate_limit_key zone=internal_chat_requests:10m rate=60r/m;');
    expect(nginxConf).toContain('limit_conn_zone $binary_remote_addr zone=internal_chat_connections:10m;');
    expect(nginxConf).toContain('limit_req_zone $api_rate_limit_key zone=api_default_requests:10m rate=180r/m;');
    expect(nginxConf).toContain('limit_conn_zone $binary_remote_addr zone=api_default_connections:10m;');

    const feedbackBlock = nginxConf.match(/location ~ \^\/api\/v1\/runtime\/sessions\/\[\^\/\]\+\/feedback\$\s*\{[\s\S]*?\}/)?.[0];
    expect(feedbackBlock).toBeDefined();
    expect(feedbackBlock).toContain('limit_req zone=widget_feedback_requests burst=10 nodelay;');
    expect(feedbackBlock).toContain('limit_conn widget_connections 10;');
    expect(feedbackBlock).toContain('client_max_body_size 32k;');
    expect(feedbackBlock).toContain('error_page 429 = @widget_rate_limited;');

    const loginBlock = nginxConf.match(/location ~ \^\/api\/v1\/auth\/\(browser\/\)\?login\$\s*\{[\s\S]*?\}/)?.[0];
    expect(loginBlock).toContain('limit_conn auth_session_connections 10;');
    expect(loginBlock).toContain('limit_conn_status 429;');

    for (const regex of [
      /location ~ \^\/api\/v1\/auth\/\(browser\/\)\?login\$\s*\{[\s\S]*?\}/,
      /location ~ \^\/api\/v1\/auth\/\(register\|\(browser\/\)\?password\/change\)\$\s*\{[\s\S]*?\}/,
      /location ~ \^\/api\/v1\/auth\/\(browser\/\)\?refresh\$\s*\{[\s\S]*?\}/,
      /location ~ \^\/api\/v1\/auth\/\(browser\/\)\?logout\$\s*\{[\s\S]*?\}/,
      /location ~ \^\/api\/v1\/widget\/\[\^\/\]\+\/sessions\$\s*\{[\s\S]*?\}/,
      /location ~ \^\/api\/v1\/runtime\/sessions\/\[\^\/\]\+\/messages\$\s*\{[\s\S]*?\}/,
      /location ~ \^\/api\/v1\/embed\/customers\/\[\^\/\]\+\/collect\$\s*\{[\s\S]*?\}/,
      /location ~ \^\/api\/v1\/embed\/customers\/\[\^\/\]\+\/\(config\|profile\)\$\s*\{[\s\S]*?\}/,
    ]) {
      const block = nginxConf.match(regex)?.[0];
      expect(block).toBeDefined();
      expect(block).toContain('client_max_body_size 64k;');
    }

    const documentsBlock = nginxConf.match(/location\s*=\s*\/api\/v1\/documents\s*\{[\s\S]*?\}/)?.[0];
    expect(documentsBlock).toBeDefined();
    expect(documentsBlock).toContain('limit_req zone=document_upload_requests burst=5 nodelay;');
    expect(documentsBlock).toContain('limit_conn document_upload_connections 3;');
    expect(documentsBlock).toContain('limit_req_status 429;');
    expect(documentsBlock).toContain('limit_conn_status 429;');
    expect(documentsBlock).toContain('error_page 429 = @api_rate_limited;');
    expect(documentsBlock).toContain('client_max_body_size 21m;');

    const internalChatBlock = nginxConf.match(/location ~ \^\/api\/v1\/\(conversations\/\[\^\/\]\+\/ask\|studio\/bots\/\[\^\/\]\+\/preview\)\$\s*\{[\s\S]*?\}/)?.[0];
    expect(internalChatBlock).toBeDefined();
    expect(internalChatBlock).toContain('limit_req zone=internal_chat_requests burst=10 nodelay;');
    expect(internalChatBlock).toContain('limit_conn internal_chat_connections 6;');
    expect(internalChatBlock).toContain('proxy_read_timeout 150s;');
    expect(internalChatBlock).toContain('error_page 429 = @api_rate_limited;');

    const generalApiBlock = nginxConf.match(/location \/api\/\s*\{[\s\S]*?\}/)?.[0];
    expect(generalApiBlock).toBeDefined();
    expect(generalApiBlock).toContain('limit_req zone=api_default_requests burst=40 nodelay;');
    expect(generalApiBlock).toContain('limit_conn api_default_connections 25;');
    expect(generalApiBlock).toContain('limit_req_status 429;');
    expect(generalApiBlock).toContain('limit_conn_status 429;');
    expect(generalApiBlock).toContain('error_page 429 = @api_rate_limited;');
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
