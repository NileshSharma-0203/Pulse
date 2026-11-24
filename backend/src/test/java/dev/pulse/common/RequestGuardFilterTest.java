package dev.pulse.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.pulse.auth.RateLimiter;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RequestGuardFilterTest {
    RateLimiter limiter = mock(RateLimiter.class);
    RequestGuardFilter filter = new RequestGuardFilter(limiter, new ObjectMapper().findAndRegisterModules());

    MockHttpServletResponse run(MockHttpServletRequest req) throws Exception {
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        return res;
    }

    @Test
    void apiResponsesGetLockedDownCspAndDocsGetSelfOnly() throws Exception {
        assertThat(run(new MockHttpServletRequest("GET", "/api/v1/organizations")).getHeader("Content-Security-Policy"))
                .isEqualTo(RequestGuardFilter.API_CSP);
        assertThat(run(new MockHttpServletRequest("GET", "/api/docs/index.html")).getHeader("Content-Security-Policy"))
                .isEqualTo(RequestGuardFilter.DOCS_CSP);
        var pub = run(new MockHttpServletRequest("GET", "/api/v1/organizations"));
        assertThat(pub.getHeader("Cross-Origin-Resource-Policy")).isEqualTo("same-origin");
    }

    @Test
    void oversizedDeclaredBodiesAreRejectedWith413() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        req.setContent(new byte[(int) RequestGuardFilter.MAX_BODY_BYTES + 1]);
        assertThat(run(req).getStatus()).isEqualTo(413);
    }

    @Test
    void publicEndpointsAreRateLimitedPerIpAuthenticatedOnesAreNot() throws Exception {
        when(limiter.tryAcquire(startsWith("public-ip:"), anyInt(), any())).thenReturn(false);
        MockHttpServletRequest pub = new MockHttpServletRequest("GET", "/api/v1/public/status/acme");
        pub.setRemoteAddr("203.0.113.9");
        var res = run(pub);
        assertThat(res.getStatus()).isEqualTo(429);
        assertThat(res.getHeader("Cross-Origin-Resource-Policy")).isEqualTo("cross-origin");
        verify(limiter).tryAcquire(eq("public-ip:203.0.113.9"), anyInt(), any());
        assertThat(run(new MockHttpServletRequest("GET", "/api/v1/organizations")).getStatus()).isEqualTo(200);
        assertThat(RequestGuardFilter.isPublic("/api/v1/heartbeat/x")).isTrue();
        assertThat(RequestGuardFilter.isPublic("/api/v1/auth/mfa/verify")).isTrue();
        assertThat(RequestGuardFilter.isPublic("/api/v1/auth/login")).isFalse();
    }
}
