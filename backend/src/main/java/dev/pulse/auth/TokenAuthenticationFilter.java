package dev.pulse.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.pulse.apikey.ApiKeyService;
import dev.pulse.common.ErrorResponse;
import dev.pulse.common.RequestIdFilter;
import dev.pulse.config.PulseProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Resolves {@code Authorization: Bearer <token>} into a {@link PulsePrincipal}. Tokens starting with
 * {@code pulse_} are API keys; anything else is treated as a JWT access token. Also applies the
 * per-principal API rate limit.
 */
public class TokenAuthenticationFilter extends OncePerRequestFilter {
    private final JwtService jwt;
    private final ApiKeyService apiKeys;
    private final RateLimiter rateLimiter;
    private final PulseProperties props;
    private final ObjectMapper mapper;
    private final SessionGuard sessions;

    public TokenAuthenticationFilter(JwtService jwt, ApiKeyService apiKeys, RateLimiter rateLimiter,
                                     PulseProperties props, ObjectMapper mapper, SessionGuard sessions) {
        this.jwt = jwt;
        this.apiKeys = apiKeys;
        this.rateLimiter = rateLimiter;
        this.props = props;
        this.mapper = mapper;
        this.sessions = sessions;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String header = req.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String token = header.substring(7).trim();
            Optional<PulsePrincipal> principal = token.startsWith("pulse_") ? apiKeys.authenticate(token) : jwt.parse(token);
            if (principal.isPresent() && !principal.get().isApiKey()
                    && !sessions.accepts(principal.get().userId(), principal.get().issuedAt())) {
                principal = Optional.empty(); // revoked, suspended or deleted user
            }
            if (principal.isPresent()) {
                PulsePrincipal p = principal.get();
                String bucket = p.isApiKey() ? "api-key:" + p.apiKeyId() : "user:" + p.userId();
                if (!rateLimiter.tryAcquire(bucket, props.rateLimit().apiPerMinute(), Duration.ofMinutes(1),
                        "GET".equals(req.getMethod()) || "HEAD".equals(req.getMethod()))) {
                    writeError(res, 429, "rate_limited", "Rate limit exceeded");
                    return;
                }
                var auth = new UsernamePasswordAuthenticationToken(p, null,
                        List.of(new SimpleGrantedAuthority(p.isApiKey() ? "ROLE_API_KEY" : "ROLE_USER")));
                SecurityContextHolder.getContext().setAuthentication(auth);
                if (p.userId() != null) MDC.put("userId", p.userId().toString());
            }
        }
        chain.doFilter(req, res);
    }

    private void writeError(HttpServletResponse res, int status, String code, String message) throws IOException {
        res.setStatus(status);
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        mapper.writeValue(res.getOutputStream(),
                new ErrorResponse(code, message, MDC.get(RequestIdFilter.MDC_KEY), Instant.now(), null));
    }
}
