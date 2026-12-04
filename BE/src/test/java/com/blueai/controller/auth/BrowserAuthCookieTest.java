package com.blueai.controller.auth;

import com.blueai.config.auth.CorsProperties;
import com.blueai.config.auth.JwtProperties;
import com.blueai.service.auth.AuthService;
import com.blueai.view.auth.AuthResponse;
import com.blueai.view.auth.LoginRequest;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BrowserAuthCookieTest {

    @Test
    void productionCookieAlwaysRequiresHttpsEvenWhenPropertyAttemptsOverrideAndNeverReturnsRefreshToken() {
        AuthService service = mock(AuthService.class);
        when(service.login(any())).thenReturn(new AuthResponse("qa-access", "qa-refresh", "Bearer", 900, null));
        MockEnvironment environment = new MockEnvironment()
                .withProperty("app.auth.cookie-secure", "false");
        environment.setActiveProfiles("prod");
        BrowserAuthController controller = new BrowserAuthController(service, new CorsProperties(), new JwtProperties(), environment);
        var result = controller.login(new LoginRequest("qa@example.test", "SyntheticPassword!"), browserRequest());
        assertThat(result.getHeaders().getFirst("Set-Cookie"))
                .contains("Secure", "HttpOnly", "SameSite=Strict", "Path=/api/v1/auth/browser")
                .doesNotContain("Domain=");
        assertThat(result.getBody().accessToken()).isEqualTo("qa-access");
        assertThat(result.getHeaders().getFirst("Cache-Control")).isEqualTo("no-store");
    }

    @Test
    void unprofiledAndQaDefaultToSecureCookieWhileQaCanOptOutForHttpTestingAndDevProfilesDefaultToNonSecure() {
        AuthService service = mock(AuthService.class);
        when(service.login(any())).thenReturn(new AuthResponse("qa-access", "qa-refresh", "Bearer", 900, null));

        // Unprofiled deployment fails closed with Secure=true
        MockEnvironment unprofiled = new MockEnvironment();
        var unprofiledCookie = new BrowserAuthController(service, new CorsProperties(), new JwtProperties(), unprofiled)
                .login(new LoginRequest("qa@example.test", "SyntheticPassword!"), browserRequest())
                .getHeaders().getFirst("Set-Cookie");
        assertThat(unprofiledCookie).contains("Secure");

        // QA defaults to Secure=true when APP_AUTH_COOKIE_SECURE is unset
        MockEnvironment qaDefault = new MockEnvironment();
        qaDefault.setActiveProfiles("qa");
        var qaDefaultCookie = new BrowserAuthController(service, new CorsProperties(), new JwtProperties(), qaDefault)
                .login(new LoginRequest("qa@example.test", "SyntheticPassword!"), browserRequest())
                .getHeaders().getFirst("Set-Cookie");
        assertThat(qaDefaultCookie).contains("Secure");

        // QA with APP_AUTH_COOKIE_SECURE=false omits Secure for HTTP QA stack
        MockEnvironment qaHttp = new MockEnvironment().withProperty("app.auth.cookie-secure", "false");
        qaHttp.setActiveProfiles("qa");
        var qaHttpCookie = new BrowserAuthController(service, new CorsProperties(), new JwtProperties(), qaHttp)
                .login(new LoginRequest("qa@example.test", "SyntheticPassword!"), browserRequest())
                .getHeaders().getFirst("Set-Cookie");
        assertThat(qaHttpCookie).doesNotContain("Secure").contains("HttpOnly", "SameSite=Strict");

        // local / dev / test default to Secure=false for local HTTP development
        for (String devProfile : new String[]{"local", "dev", "test"}) {
            MockEnvironment devEnv = new MockEnvironment();
            devEnv.setActiveProfiles(devProfile);
            var devCookie = new BrowserAuthController(service, new CorsProperties(), new JwtProperties(), devEnv)
                    .login(new LoginRequest("qa@example.test", "SyntheticPassword!"), browserRequest())
                    .getHeaders().getFirst("Set-Cookie");
            assertThat(devCookie).as("profile %s", devProfile).doesNotContain("Secure");
        }
    }

    private static MockHttpServletRequest browserRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Origin", "http://localhost:3000");
        request.addHeader("X-BlueAI-Browser", "1");
        return request;
    }
}
