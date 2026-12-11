package com.blueai.auth.config;

import com.blueai.studio.config.WidgetProtectionProperties;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Profiles;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.mock.env.MockEnvironment;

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
                .withProperty("spring.datasource.password", "database-" + "x".repeat(48))
                .withProperty("app.ai-quota.enabled", "true")
                .withProperty("app.auth.public-registration-enabled", "false")
                .withProperty("app.rag.allow-shared-demo-knowledge", "false")
                .withProperty("app.bootstrap-admin.email", "ops@example.test")
                .withProperty("app.bootstrap-admin.password", "admin-" + "x".repeat(48));
        JwtProperties jwtProperties = new JwtProperties();
        jwtProperties.setSecret(Base64.getEncoder().encodeToString(new byte[48]));
        CorsProperties corsProperties = new CorsProperties();
        corsProperties.setAllowedOrigins(List.of("https://app.example.test"));
        corsProperties.setWidgetAllowedOrigins(List.of("https://widget.example.test"));
        WidgetProtectionProperties widgetProperties = new WidgetProtectionProperties();
        widgetProperties.setRedisEnabled(true);
        widgetProperties.setClientKeySalt("salt-" + "x".repeat(48));
        widgetProperties.setTrustForwardedHeaders(true);
        widgetProperties.setTrustedProxyCidrs(List.of("172.30.0.10/32"));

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
    void qaProfileAllowsExplicitHttpOriginsWhileEnforcingSecretsQuotaAndForbiddingWildcards() {
        MockEnvironment qaEnv = safeEnvironment();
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
    void mainApplicationPropertiesRemovesDefaultSecretsAndLocalWorkerEnvImport() throws Exception {
        var mainDefaults = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application.properties"));
        MockEnvironment resolver = new MockEnvironment();
        assertThat(resolver.resolvePlaceholders(mainDefaults.getProperty("app.jwt.secret"))).isEmpty();
        assertThat(resolver.resolvePlaceholders(mainDefaults.getProperty("app.bootstrap-admin.email"))).isEmpty();
        assertThat(resolver.resolvePlaceholders(mainDefaults.getProperty("app.bootstrap-admin.password"))).isEmpty();
        assertThat(mainDefaults.getProperty("spring.config.import")).isNull();

        var localDefaults = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application-local.properties"));
        assertThat(localDefaults.getProperty("spring.config.import")).contains(".env.worker.properties");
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
                .withProperty("spring.datasource.password", "database-" + "x".repeat(48))
                .withProperty("app.ai-quota.enabled", "true")
                .withProperty("app.auth.public-registration-enabled", "false")
                .withProperty("app.rag.allow-shared-demo-knowledge", "false")
                .withProperty("app.bootstrap-admin.email", "")
                .withProperty("app.bootstrap-admin.password", "");
    }
}
