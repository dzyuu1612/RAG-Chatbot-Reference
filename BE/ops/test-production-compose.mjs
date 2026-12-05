import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const repoRoot = fileURLToPath(new URL('../../', import.meta.url));

function renderProductionCompose(extraEnv = {}) {
  // Explicitly use the non-secret frontend example instead of BE/.env, then
  // supply synthetic production settings. Never print the rendered environment.
  const baseEnv = {
    ...process.env,
    GOOGLE_API_KEY: 'ci-not-a-real-provider-key',
    DB_PASSWORD: 'ci-not-a-real-db-password',
    MYSQL_ROOT_PASSWORD: 'ci-not-a-real-root-password',
    REDIS_PASSWORD: 'ci-not-a-real-redis-password-xxxxxxxxxxxxxxxx',
    APP_JWT_SECRET: 'MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=',
    APP_DATA_ENCRYPTION_KEYS: 'v1:Y2ktZGF0YS1lbmNyeXB0aW9uLWtleS0zMi1ieXRlcy1sb25nIQ==',
    APP_CUSTOMER_VIEWER_TOKEN_SECRET: 'ci-viewer-token-secret-xxxxxxxxxxxxxxxxxxxxxxxxxxxx',
    APP_WORKER_API_KEY: 'ci-worker-secret-xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx',
    APP_CORS_ALLOWED_ORIGINS: 'https://app.example.test',
    APP_WIDGET_ALLOWED_ORIGINS: 'https://widget.example.test',
    APP_WIDGET_CLIENT_KEY_SALT: 'ci-widget-salt-xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx',
    APP_BOOTSTRAP_ADMIN_EMAIL: '',
    APP_BOOTSTRAP_ADMIN_PASSWORD: '',
    ALERTMANAGER_WEBHOOK_URL: 'https://alerts.example.test/webhook',
    FRONTEND_BIND_ADDRESS: '',
    FRONTEND_BIND_PORT: '',
    NGINX_TRUSTED_PROXY_CIDRS: '',
    NGINX_TRUST_CLOUDFLARE_IPS: '',
    APP_WIDGET_TRUSTED_PROXY_CIDRS: '',
    ...extraEnv,
  };
  const result = spawnSync(
    'docker',
    ['compose', '--env-file', 'FE/.env.example', '-f', 'BE/compose.yaml', '-f', 'BE/compose.production.yaml', 'config', '--format', 'json'],
    { cwd: repoRoot, encoding: 'utf8', timeout: 30_000, env: baseEnv },
  );
  if (result.error || result.status !== 0) {
    throw new Error(`Compose validation failed: ${result.error?.message ?? result.stderr}`);
  }
  return JSON.parse(result.stdout);
}

const { services, networks } = renderProductionCompose();
for (const [name, service] of Object.entries(services)) {
  if (name !== 'frontend') assert.equal(service.ports?.length ?? 0, 0, `${name} must not publish a host port`);
}
assert.equal(services.frontend.ports.length, 1);
assert.equal(services.frontend.ports[0].target, 80);
assert.equal(services.frontend.ports[0].published, '80');
assert.equal(services.frontend.ports[0].host_ip, '127.0.0.1');
for (const name of ['mysql', 'redis', 'rag-ai', 'auth-api', 'frontend']) {
  assert.equal(services[name].restart, 'unless-stopped', `${name} restart policy`);
  assert(services[name].healthcheck?.test?.length, `${name} healthcheck missing`);
  assert.notEqual(services[name].healthcheck.disable, true, `${name} healthcheck disabled`);
}
assert.equal(services.frontend.depends_on['auth-api'].condition, 'service_healthy');
assert.equal(services['auth-api'].depends_on.mysql.condition, 'service_healthy');
assert.equal(services['auth-api'].depends_on['rag-ai'].condition, 'service_healthy');
assert.equal(services['auth-api'].depends_on.redis.condition, 'service_healthy');
assert.equal(services['auth-api'].environment.SPRING_PROFILES_ACTIVE, 'prod');
assert.equal(services['auth-api'].environment.DB_SSL_MODE, 'PREFERRED');
assert.equal(services['auth-api'].environment.APP_DOCUMENTS_STORAGE_BACKEND, 'local');
assert(services['auth-api'].environment.APP_DATA_ENCRYPTION_KEYS, 'APP_DATA_ENCRYPTION_KEYS must be wired');
assert(services['auth-api'].environment.APP_CUSTOMER_VIEWER_TOKEN_SECRET, 'APP_CUSTOMER_VIEWER_TOKEN_SECRET must be wired');
assert(services['auth-api'].environment.SPRING_DATA_REDIS_PASSWORD, 'SPRING_DATA_REDIS_PASSWORD must be wired');
assert.equal(services['auth-api'].environment.APP_WIDGET_REQUIRE_ORIGIN, 'true');
assert.equal(services['auth-api'].environment.APP_CUSTOMERS_REQUIRE_CONSENT_ON_EMBED, 'true');
assert.equal(services['auth-api'].environment.APP_CUSTOMERS_REQUIRE_EMBED_ALLOWED_ORIGINS, 'true');
assert.equal(services['rag-ai'].environment.VECTOR_BACKEND, 'faiss');
assert.equal(services['rag-ai'].environment.QDRANT_URL, '');
assert.equal(services['rag-ai'].environment.QDRANT_API_KEY, '');
assert.equal(services['auth-api'].environment.APP_RAG_WORKER_ORIGIN, 'http://rag-ai:8000');
assert.equal(services['auth-api'].environment.APP_PUBLIC_REGISTRATION_ENABLED, 'false');
assert.equal(services['auth-api'].environment.APP_RAG_ALLOW_SHARED_DEMO_KNOWLEDGE, 'false');
assert.equal(services['auth-api'].environment.APP_WIDGET_TRUST_FORWARDED_HEADERS, 'true');
assert.equal(services['auth-api'].environment.APP_WIDGET_TRUSTED_PROXY_CIDRS, '172.30.250.2/32');
assert.equal(services.frontend.environment.NGINX_REQUIRE_TRUSTED_PROXY_CIDRS, 'true');
assert.equal(services.frontend.environment.NGINX_TRUST_CLOUDFLARE_IPS, 'false');
assert(services.frontend.networks.public_ingress !== undefined, 'frontend must join public_ingress');
assert.equal(services.frontend.networks.edge_proxy?.ipv4_address, '172.30.250.2', 'frontend must have static edge_proxy IP');
assert.equal(services.frontend.networks.default, undefined, 'frontend must be isolated from default network');
assert(services['auth-api'].networks.default !== undefined, 'auth-api must stay on default network for outbound partner egress');
assert(services['auth-api'].networks.edge_proxy !== undefined, 'auth-api must join edge_proxy');
assert(services['auth-api'].networks.monitoring !== undefined, 'auth-api must join monitoring');
assert.equal(services['rag-ai'].networks.edge_proxy, undefined, 'rag-ai must not join edge_proxy');
assert.equal(networks.edge_proxy.internal, true, 'edge_proxy must be internal: true');
assert.equal(networks.public_ingress.ipam.config[0].gateway, '172.30.249.1');
assert(services['auth-api'].healthcheck.test.includes('http://127.0.0.1:8080/actuator/health'));
assert(services.frontend.healthcheck.test.includes('http://127.0.0.1/index.html'));

// Shared-server override check (Host Nginx on :80/:443 -> 127.0.0.1:8088 + Cloudflare real-IP).
const sharedServer = renderProductionCompose({
  FRONTEND_BIND_ADDRESS: '127.0.0.1',
  FRONTEND_BIND_PORT: '8088',
  NGINX_TRUSTED_PROXY_CIDRS: '172.30.249.1/32',
  NGINX_TRUST_CLOUDFLARE_IPS: 'true',
  APP_WIDGET_TRUSTED_PROXY_SECRET: 'ci-edge-proxy-secret-xxxxxxxxxxxxxxxxxxxxxxxxxxxx',
});
assert.equal(sharedServer.services.frontend.ports[0].published, '8088');
assert.equal(sharedServer.services.frontend.ports[0].host_ip, '127.0.0.1');
assert.equal(sharedServer.services.frontend.environment.NGINX_TRUSTED_PROXY_CIDRS, '172.30.249.1/32');
assert.equal(sharedServer.services.frontend.environment.NGINX_TRUST_CLOUDFLARE_IPS, 'true');
assert.equal(
  sharedServer.services.frontend.environment.NGINX_EDGE_PROXY_SECRET,
  sharedServer.services['auth-api'].environment.APP_WIDGET_TRUSTED_PROXY_SECRET,
);

console.log('Production Compose PASS: private ports, isolated edge_proxy/public_ingress networks, shared-server port override, production gates, restart/health and startup dependencies.');
