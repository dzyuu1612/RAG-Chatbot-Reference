package com.blueai.config.auth;

import com.blueai.config.studio.WidgetProtectionProperties;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Profiles;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.mock.env.MockEnvironment;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductionSecurityConfigurationValidatorTest {

    @Test
    void rejectsDevelopmentDefaultsAndUnsafePublicWidgetSettings() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("app.worker.api-key", "local-worker-api-key-change-before-production")
                .withProperty("app.auth.public-registration-enabled", "true")
                .withProperty("app.rag.allow-shared-demo-knowledge", "true");
        JwtProperties jwtProperties = new JwtProperties();
        CorsProperties corsProperties = new CorsProperties();
        WidgetProtectionProperties widgetProperties = new WidgetProtectionProperties();

        assertThatThrownBy(() -> validator(widgetProperties, corsProperties, jwtProperties, environment).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APP_WIDGET_REDIS_ENABLED")
                .hasMessageContaining("APP_JWT_SECRET")
                .hasMessageContaining("APP_DATA_ENCRYPTION_KEYS")
                .hasMessageContaining("APP_CUSTOMER_VIEWER_TOKEN_SECRET")
                .hasMessageContaining("APP_WORKER_API_KEY")
                .hasMessageContaining("DB_PASSWORD")
                .hasMessageContaining("APP_AI_QUOTA_ENABLED")
                .hasMessageContaining("APP_CORS_ALLOWED_ORIGINS")
                .hasMessageContaining("APP_WIDGET_ALLOWED_ORIGINS")
                .hasMessageContaining("APP_PUBLIC_REGISTRATION_ENABLED")
                .hasMessageContaining("APP_RAG_ALLOW_SHARED_DEMO_KNOWLEDGE");
    }

    @Test
    void acceptsACompleteExplicitProductionConfiguration() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("app.worker.api-key", "worker-" + "x".repeat(48))
                .withProperty("app.data-encryption-keys", "v1:data-enc-" + "k".repeat(48))
                .withProperty("app.customer.viewer-token-secret", "viewer-tok-" + "v".repeat(48))
                .withProperty("app.widget.protection.require-origin", "true")
                .withProperty("app.customers.require-consent-on-embed", "true")
                .withProperty("spring.datasource.password", "database-" + "x".repeat(48))
                .withProperty("app.ai-quota.enabled", "true")
                .withProperty("app.auth.public-registration-enabled", "false")
                .withProperty("app.rag.allow-shared-demo-knowledge", "false")
                .withProperty("app.bootstrap-admin.email", "ops@example.test")
                .withProperty("app.bootstrap-admin.password", "admin-" + "x".repeat(48));
        environment.setActiveProfiles("prod");
        JwtProperties jwtProperties = new JwtProperties();
        jwtProperties.setSecret(Base64.getEncoder().encodeToString(new byte[48]));
        CorsProperties corsProperties = new CorsProperties();
        corsProperties.setAllowedOrigins(List.of("https://app.example.test"));
        corsProperties.setWidgetAllowedOrigins(List.of("https://widget.example.test"));
        WidgetProtectionProperties widgetProperties = new WidgetProtectionProperties();
        widgetProperties.setRedisEnabled(true);
        widgetProperties.setClientKeySalt("salt-" + "x".repeat(48));
        widgetProperties.setTrustForwardedHeaders(true);
        widgetProperties.setTrustedProxyCidrs(List.of("172.30.250.2/32"));

        assertThatCode(() -> validator(widgetProperties, corsProperties, jwtProperties, environment).validate())
                .doesNotThrowAnyException();
    }

    @Test
    void acceptsProductionWithoutSmtpOrPasswordResetConfiguration() {
        MockEnvironment environment = safeEnvironment();
        assertThatCode(() -> validator(
                safeWidgetProperties(), safeCorsProperties(), safeJwtProperties(), environment
        ).validate()).doesNotThrowAnyException();
    }

    @Test
    void validatorIsFailClosedForUnprofiledQaStagingAndProdWhileExcludingLocalDevTest() {
        Profile profile = ProductionSecurityConfigurationValidator.class.getAnnotation(Profile.class);
        assertThat(profile).isNotNull();
        Profiles compiled = Profiles.of(profile.value());

        for (String enforcedProfile : List.of("prod", "production", "staging", "qa")) {
            MockEnvironment env = new MockEnvironment();
            env.setActiveProfiles(enforcedProfile);
            assertThat(env.acceptsProfiles(compiled))
                    .as("validator must run under profile '%s'", enforcedProfile)
                    .isTrue();
        }
        MockEnvironment unprofiled = new MockEnvironment();
        assertThat(unprofiled.acceptsProfiles(compiled))
                .as("validator must run under unnamed default profile")
                .isTrue();

        for (String devProfile : List.of("local", "dev", "test")) {
            MockEnvironment env = new MockEnvironment();
            env.setActiveProfiles(devProfile);
            assertThat(env.acceptsProfiles(compiled))
                    .as("validator must skip profile '%s'", devProfile)
                    .isFalse();
        }
    }

    @Test
    void qaProfileAllowsExplicitHttpOriginsAndQaViewerTokenDefaultWhileEnforcingSecretsQuotaAndForbiddingWildcards() {
        MockEnvironment qaEnv = safeEnvironment()
                .withProperty("app.customer.viewer-token-secret", ProductionSecurityConfigurationValidator.QA_DEFAULT_VIEWER_TOKEN_SECRET)
                .withProperty("app.widget.protection.require-origin", "false")
                .withProperty("app.customers.require-consent-on-embed", "false");
        qaEnv.setActiveProfiles("qa");

        CorsProperties qaCors = new CorsProperties();
        qaCors.setAllowedOrigins(List.of("http://localhost:8088", "http://192.168.1.25:8088"));
        qaCors.setWidgetAllowedOrigins(List.of("http://localhost:8088", "http://qa-sandbox:9090"));

        assertThatCode(() -> validator(safeWidgetProperties(), qaCors, safeJwtProperties(), qaEnv).validate())
                .doesNotThrowAnyException();

        // Wildcard origins remain forbidden in QA
        CorsProperties wildcardWidgetCors = new CorsProperties();
        wildcardWidgetCors.setAllowedOrigins(List.of("http://localhost:8088"));
        wildcardWidgetCors.setWidgetAllowedOrigins(List.of("*"));
        assertThatThrownBy(() -> validator(safeWidgetProperties(), wildcardWidgetCors, safeJwtProperties(), qaEnv).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APP_WIDGET_ALLOWED_ORIGINS");

        // Quota must remain enabled in QA
        MockEnvironment qaWithoutQuota = safeEnvironment().withProperty("app.ai-quota.enabled", "false");
        qaWithoutQuota.setActiveProfiles("qa");
        assertThatThrownBy(() -> validator(safeWidgetProperties(), qaCors, safeJwtProperties(), qaWithoutQuota).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APP_AI_QUOTA_ENABLED must be true");

        // Non-QA profiles (unnamed, staging, prod) still reject HTTP / localhost origins
        for (String strictProfile : List.of("", "staging", "prod")) {
            MockEnvironment strictEnv = safeEnvironment();
            if (!strictProfile.isEmpty()) {
                strictEnv.setActiveProfiles(strictProfile);
            }
            assertThatThrownBy(() -> validator(safeWidgetProperties(), qaCors, safeJwtProperties(), strictEnv).validate())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("APP_CORS_ALLOWED_ORIGINS")
                    .hasMessageContaining("APP_WIDGET_ALLOWED_ORIGINS");
        }
    }

    @Test
    void mainAndProdApplicationPropertiesRemoveDefaultSecretsAndEnforceProdGuardrails() throws Exception {
        var mainDefaults = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application.properties"));
        MockEnvironment resolver = new MockEnvironment();
        assertThat(resolver.resolvePlaceholders(mainDefaults.getProperty("app.jwt.secret"))).isEmpty();
        assertThat(resolver.resolvePlaceholders(mainDefaults.getProperty("app.data-encryption-keys"))).isEmpty();
        assertThat(resolver.resolvePlaceholders(mainDefaults.getProperty("app.customer.viewer-token-secret", ""))).isEmpty();
        assertThat(resolver.resolvePlaceholders(mainDefaults.getProperty("app.bootstrap-admin.email"))).isEmpty();
        assertThat(resolver.resolvePlaceholders(mainDefaults.getProperty("app.bootstrap-admin.password"))).isEmpty();
        assertThat(mainDefaults.getProperty("spring.config.import")).isNull();

        var localDefaults = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application-local.properties"));
        assertThat(localDefaults.getProperty("spring.config.import")).contains(".env.worker.properties");

        var prodDefaults = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application-prod.properties"));
        assertThat(resolver.resolvePlaceholders(prodDefaults.getProperty("app.customer.viewer-token-secret"))).isEmpty();
        assertThat(resolver.resolvePlaceholders(prodDefaults.getProperty("app.widget.protection.require-origin"))).isEqualTo("true");
        assertThat(resolver.resolvePlaceholders(prodDefaults.getProperty("app.customers.require-consent-on-embed"))).isEqualTo("true");

        var qaDefaults = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application-qa.properties"));
        assertThat(resolver.resolvePlaceholders(qaDefaults.getProperty("app.customer.viewer-token-secret")))
                .isEqualTo(ProductionSecurityConfigurationValidator.QA_DEFAULT_VIEWER_TOKEN_SECRET);
    }

    @Test
    void missingDatabasePasswordCannotFallBackToAHardcodedCredential() throws Exception {
        var defaults = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application.properties"));
        MockEnvironment environment = safeEnvironment();
        environment.setProperty("spring.datasource.password",
                new MockEnvironment().resolvePlaceholders(defaults.getProperty("spring.datasource.password")));
        assertThatThrownBy(() -> validator(
                safeWidgetProperties(), safeCorsProperties(), safeJwtProperties(), environment
        ).validate()).isInstanceOf(IllegalStateException.class).hasMessageContaining("DB_PASSWORD");
    }

    @Test
    void rejectsForwardedHeaderTrustWithoutAProxyAllowlist() {
        WidgetProtectionProperties widgetProperties = safeWidgetProperties();
        widgetProperties.setTrustForwardedHeaders(true);

        assertThatThrownBy(() -> validator(
                widgetProperties,
                safeCorsProperties(),
                safeJwtProperties(),
                safeEnvironment()
        ).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APP_WIDGET_TRUSTED_PROXY_CIDRS");
    }

    @Test
    void rejectsAProxyAllowlistThatTrustsEveryRemoteAddress() {
        WidgetProtectionProperties widgetProperties = safeWidgetProperties();
        widgetProperties.setTrustForwardedHeaders(true);
        widgetProperties.setTrustedProxyCidrs(List.of("0.0.0.0/0"));

        assertThatThrownBy(() -> validator(
                widgetProperties,
                safeCorsProperties(),
                safeJwtProperties(),
                safeEnvironment()
        ).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APP_WIDGET_TRUSTED_PROXY_CIDRS");
    }

    @Test
    void rejectsMissingShortDevDefaultOrJwtMatchingDataEncryptionKeysOutsideQa() {
        JwtProperties jwtProperties = safeJwtProperties();
        String jwtSecret = jwtProperties.getSecret();

        // 1. Blank APP_DATA_ENCRYPTION_KEYS in prod
        MockEnvironment missingKeys = safeEnvironment().withProperty("app.data-encryption-keys", "");
        missingKeys.setActiveProfiles("prod");
        assertThatThrownBy(() -> validator(safeWidgetProperties(), safeCorsProperties(), jwtProperties, missingKeys).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APP_DATA_ENCRYPTION_KEYS");

        // 2. Key shorter than 32 chars
        MockEnvironment shortKey = safeEnvironment().withProperty("app.data-encryption-keys", "v1:too-short-secret");
        shortKey.setActiveProfiles("prod");
        assertThatThrownBy(() -> validator(safeWidgetProperties(), safeCorsProperties(), jwtProperties, shortKey).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APP_DATA_ENCRYPTION_KEYS");

        // 3. Development default key
        MockEnvironment devKey = safeEnvironment().withProperty(
                "app.data-encryption-keys", "v1:" + DataEncryptionKeyRing.DEVELOPMENT_DEFAULT_KEY);
        devKey.setActiveProfiles("prod");
        assertThatThrownBy(() -> validator(safeWidgetProperties(), safeCorsProperties(), jwtProperties, devKey).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APP_DATA_ENCRYPTION_KEYS");

        // 4. Reusing APP_JWT_SECRET inside APP_DATA_ENCRYPTION_KEYS
        MockEnvironment reusedJwtKey = safeEnvironment().withProperty(
                "app.data-encryption-keys", "v2:" + "k".repeat(40) + ",v1:" + jwtSecret);
        reusedJwtKey.setActiveProfiles("prod");
        assertThatThrownBy(() -> validator(safeWidgetProperties(), safeCorsProperties(), jwtProperties, reusedJwtKey).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APP_DATA_ENCRYPTION_KEYS");
    }

    @Test
    void rejectsMissingShortQaDefaultPlaceholderOrReusedViewerTokenSecretOutsideQa() {
        byte[] rawJwtBytes = "0123456789abcdef0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
        JwtProperties jwtProperties = new JwtProperties();
        jwtProperties.setSecret(Base64.getEncoder().encodeToString(rawJwtBytes));

        // 1. Blank viewer token secret in prod
        MockEnvironment blankSecret = safeEnvironment().withProperty("app.customer.viewer-token-secret", "");
        blankSecret.setActiveProfiles("prod");
        assertThatThrownBy(() -> validator(safeWidgetProperties(), safeCorsProperties(), jwtProperties, blankSecret).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APP_CUSTOMER_VIEWER_TOKEN_SECRET");

        // 2. Shorter than 32 characters
        MockEnvironment shortSecret = safeEnvironment().withProperty("app.customer.viewer-token-secret", "short-viewer-secret");
        shortSecret.setActiveProfiles("prod");
        assertThatThrownBy(() -> validator(safeWidgetProperties(), safeCorsProperties(), jwtProperties, shortSecret).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APP_CUSTOMER_VIEWER_TOKEN_SECRET");

        // 3. QA sandbox default used in prod
        MockEnvironment qaDefaultInProd = safeEnvironment().withProperty(
                "app.customer.viewer-token-secret",
                ProductionSecurityConfigurationValidator.QA_DEFAULT_VIEWER_TOKEN_SECRET
        );
        qaDefaultInProd.setActiveProfiles("prod");
        assertThatThrownBy(() -> validator(safeWidgetProperties(), safeCorsProperties(), jwtProperties, qaDefaultInProd).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APP_CUSTOMER_VIEWER_TOKEN_SECRET");

        // 4. Placeholder value from .env.production.example
        MockEnvironment placeholderInProd = safeEnvironment().withProperty(
                "app.customer.viewer-token-secret",
                "replace-with-a-new-random-viewer-token-secret-at-least-32-chars"
        );
        placeholderInProd.setActiveProfiles("prod");
        assertThatThrownBy(() -> validator(safeWidgetProperties(), safeCorsProperties(), jwtProperties, placeholderInProd).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APP_CUSTOMER_VIEWER_TOKEN_SECRET");

        // 5. Reusing APP_JWT_SECRET (either Base64 string or decoded bytes)
        for (String matchingJwt : List.of(jwtProperties.getSecret(), new String(rawJwtBytes, StandardCharsets.UTF_8))) {
            MockEnvironment reusedJwt = safeEnvironment().withProperty("app.customer.viewer-token-secret", matchingJwt);
            reusedJwt.setActiveProfiles("prod");
            assertThatThrownBy(() -> validator(safeWidgetProperties(), safeCorsProperties(), jwtProperties, reusedJwt).validate())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("APP_CUSTOMER_VIEWER_TOKEN_SECRET");
        }

        // 6. Reusing APP_DATA_ENCRYPTION_KEYS secret
        MockEnvironment reusedEncryptionKey = safeEnvironment()
                .withProperty("app.data-encryption-keys", "v1:shared-secret-" + "e".repeat(32))
                .withProperty("app.customer.viewer-token-secret", "shared-secret-" + "e".repeat(32));
        reusedEncryptionKey.setActiveProfiles("prod");
        assertThatThrownBy(() -> validator(safeWidgetProperties(), safeCorsProperties(), jwtProperties, reusedEncryptionKey).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APP_CUSTOMER_VIEWER_TOKEN_SECRET");
    }

    @Test
    void enforcesWidgetRequireOriginConsentOnEmbedAndOptionalProxySecretInProdAndProductionProfiles() {
        for (String prodProfile : List.of("prod", "production")) {
            MockEnvironment disabledOrigin = safeEnvironment()
                    .withProperty("app.widget.protection.require-origin", "false");
            disabledOrigin.setActiveProfiles(prodProfile);
            assertThatThrownBy(() -> validator(safeWidgetProperties(), safeCorsProperties(), safeJwtProperties(), disabledOrigin).validate())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("APP_WIDGET_REQUIRE_ORIGIN");

            MockEnvironment disabledConsent = safeEnvironment()
                    .withProperty("app.customers.require-consent-on-embed", "false");
            disabledConsent.setActiveProfiles(prodProfile);
            assertThatThrownBy(() -> validator(safeWidgetProperties(), safeCorsProperties(), safeJwtProperties(), disabledConsent).validate())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("APP_CUSTOMERS_REQUIRE_CONSENT_ON_EMBED");
        }

        JwtProperties jwtProperties = safeJwtProperties();
        MockEnvironment weakProxySecret = safeEnvironment()
                .withProperty("app.widget.protection.trusted-proxy-secret", "too-short");
        weakProxySecret.setActiveProfiles("prod");
        assertThatThrownBy(() -> validator(safeWidgetProperties(), safeCorsProperties(), jwtProperties, weakProxySecret).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APP_WIDGET_TRUSTED_PROXY_SECRET");

        MockEnvironment jwtReusedProxySecret = safeEnvironment()
                .withProperty("app.widget.protection.trusted-proxy-secret", jwtProperties.getSecret());
        jwtReusedProxySecret.setActiveProfiles("prod");
        assertThatThrownBy(() -> validator(safeWidgetProperties(), safeCorsProperties(), jwtProperties, jwtReusedProxySecret).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APP_WIDGET_TRUSTED_PROXY_SECRET");

        MockEnvironment strongProxySecret = safeEnvironment()
                .withProperty("app.widget.protection.trusted-proxy-secret", "edge-proxy-secret-" + "p".repeat(32));
        strongProxySecret.setActiveProfiles("prod");
        assertThatCode(() -> validator(safeWidgetProperties(), safeCorsProperties(), jwtProperties, strongProxySecret).validate())
                .doesNotThrowAnyException();
    }

    private ProductionSecurityConfigurationValidator validator(
            WidgetProtectionProperties widgetProperties,
            CorsProperties corsProperties,
            JwtProperties jwtProperties,
            MockEnvironment environment
    ) {
        return new ProductionSecurityConfigurationValidator(widgetProperties, corsProperties, jwtProperties, environment);
    }

    private WidgetProtectionProperties safeWidgetProperties() {
        WidgetProtectionProperties properties = new WidgetProtectionProperties();
        properties.setRedisEnabled(true);
        properties.setClientKeySalt("salt-" + "x".repeat(48));
        return properties;
    }

    private CorsProperties safeCorsProperties() {
        CorsProperties properties = new CorsProperties();
        properties.setAllowedOrigins(List.of("https://app.example.test"));
        properties.setWidgetAllowedOrigins(List.of("https://widget.example.test"));
        return properties;
    }

    private JwtProperties safeJwtProperties() {
        JwtProperties properties = new JwtProperties();
        properties.setSecret(Base64.getEncoder().encodeToString(new byte[48]));
        return properties;
    }

    private MockEnvironment safeEnvironment() {
        return new MockEnvironment()
                .withProperty("app.worker.api-key", "worker-" + "x".repeat(48))
                .withProperty("app.data-encryption-keys", "v1:data-enc-" + "d".repeat(48))
                .withProperty("app.customer.viewer-token-secret", "viewer-tok-" + "v".repeat(48))
                .withProperty("app.widget.protection.require-origin", "true")
                .withProperty("app.customers.require-consent-on-embed", "true")
                .withProperty("spring.datasource.password", "database-" + "x".repeat(48))
                .withProperty("app.ai-quota.enabled", "true")
                .withProperty("app.auth.public-registration-enabled", "false")
                .withProperty("app.rag.allow-shared-demo-knowledge", "false")
                .withProperty("app.bootstrap-admin.email", "")
                .withProperty("app.bootstrap-admin.password", "");
    }
}
