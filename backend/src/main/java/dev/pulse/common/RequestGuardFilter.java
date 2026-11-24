package dev.pulse.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.pulse.auth.RateLimiter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Edge protections applied before authentication:
 * <ul>
 *   <li>Request bodies are capped at {@link #MAX_BODY_BYTES} (declared and streamed length).</li>
 *   <li>Unauthenticated public endpoints (status pages, heartbeats, MFA verification, invitation
 *       previews) are rate limited per client IP.</li>
 *   <li>Content-Security-Policy: API responses may not load anything; Swagger UI gets a
 *       self-only policy.</li>
 * </ul>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RequestGuardFilter extends OncePerRequestFilter {
    public static final long MAX_BODY_BYTES = 256 * 1024;
    static final int PUBLIC_REQUESTS_PER_MINUTE = 300;
    static final String API_CSP = "default-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'";
    static final String DOCS_CSP = "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; "
            + "img-src 'self' data:; frame-ancestors 'none'; base-uri 'self'; form-action 'self'";

    private final RateLimiter rateLimiter;
    private final ObjectMapper mapper;

    public RequestGuardFilter(RateLimiter rateLimiter, ObjectMapper mapper) {
        this.rateLimiter = rateLimiter;
        this.mapper = mapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String path = req.getRequestURI();
        boolean docs = path.startsWith("/api/docs") || path.startsWith("/api/swagger-ui") || path.startsWith("/swagger-ui");
        res.setHeader("Content-Security-Policy", docs ? DOCS_CSP : API_CSP);
        res.setHeader("Cross-Origin-Opener-Policy", "same-origin");
        res.setHeader("Cross-Origin-Resource-Policy", path.startsWith("/api/v1/public/") ? "cross-origin" : "same-origin");
        res.setHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=()");

        if (req.getContentLengthLong() > MAX_BODY_BYTES) {
            reject(res, 413, "payload_too_large", "Request body exceeds " + MAX_BODY_BYTES / 1024 + " KB");
            return;
        }
        if (isPublic(path) && !rateLimiter.tryAcquire("public-ip:" + req.getRemoteAddr(), PUBLIC_REQUESTS_PER_MINUTE, Duration.ofMinutes(1))) {
            reject(res, 429, "rate_limited", "Too many requests");
            return;
        }
        chain.doFilter(new LimitedRequest(req), res);
    }

    static boolean isPublic(String path) {
        return path.startsWith("/api/v1/public/") || path.startsWith("/api/v1/heartbeat/")
                || path.startsWith("/api/v1/invitations/") || path.equals("/api/v1/auth/mfa/verify");
    }

    private void reject(HttpServletResponse res, int status, String code, String message) throws IOException {
        res.setStatus(status);
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        mapper.writeValue(res.getOutputStream(), new ErrorResponse(code, message, MDC.get(RequestIdFilter.MDC_KEY), Instant.now(), null));
    }

    /** Enforces the limit for chunked bodies that declare no Content-Length. */
    static class LimitedRequest extends HttpServletRequestWrapper {
        LimitedRequest(HttpServletRequest r) {
            super(r);
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            ServletInputStream in = super.getInputStream();
            return new ServletInputStream() {
                long count;

                @Override
                public int read() throws IOException {
                    int b = in.read();
                    if (b >= 0 && ++count > MAX_BODY_BYTES) throw new IOException("Request body too large");
                    return b;
                }

                @Override
                public int read(byte[] buf, int off, int len) throws IOException {
                    int n = in.read(buf, off, len);
                    if (n > 0 && (count += n) > MAX_BODY_BYTES) throw new IOException("Request body too large");
                    return n;
                }

                @Override
                public boolean isFinished() {
                    return in.isFinished();
                }

                @Override
                public boolean isReady() {
                    return in.isReady();
                }

                @Override
                public void setReadListener(ReadListener l) {
                    in.setReadListener(l);
                }
            };
        }
    }
}
