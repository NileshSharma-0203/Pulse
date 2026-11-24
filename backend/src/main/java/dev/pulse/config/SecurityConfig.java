package dev.pulse.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.pulse.apikey.ApiKeyService;
import dev.pulse.auth.JwtService;
import dev.pulse.auth.OAuthLoginHandler;
import dev.pulse.auth.RateLimiter;
import dev.pulse.auth.TokenAuthenticationFilter;
import dev.pulse.common.ErrorResponse;
import dev.pulse.common.RequestIdFilter;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration
public class SecurityConfig {

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, JwtService jwt, ApiKeyService apiKeys, RateLimiter rateLimiter,
                                    PulseProperties props, ObjectMapper mapper, OAuthLoginHandler oauthHandler,
                                    OAuthLoginHandler.GitHubAwareUserService oauthUserService,
                                    dev.pulse.auth.SessionGuard sessions) throws Exception {
        http
            .csrf(c -> c.disable()) // Bearer tokens are not ambient; cookie endpoints require X-Pulse-Client (see AuthController)
            .cors(c -> c.configurationSource(cors(props)))
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED)) // only for OAuth state
            .httpBasic(b -> b.disable())
            .formLogin(f -> f.disable())
            .headers(h -> h
                .httpStrictTransportSecurity(hsts -> hsts.includeSubDomains(true).maxAgeInSeconds(31536000))
                .frameOptions(f -> f.deny())
                .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN)))
            .authorizeHttpRequests(a -> a
                .requestMatchers("/actuator/health/**", "/actuator/info", "/actuator/prometheus").permitAll()
                .requestMatchers("/api/docs/**", "/api/swagger-ui/**", "/api/v1/openapi.json/**", "/swagger-ui/**", "/v3/api-docs/**").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login", "/api/v1/auth/refresh",
                        "/api/v1/auth/logout", "/api/v1/auth/verify-email", "/api/v1/auth/resend-verification",
                        "/api/v1/auth/forgot-password", "/api/v1/auth/reset-password", "/api/v1/auth/mfa/verify").permitAll()
                .requestMatchers("/api/v1/auth/oauth/**", "/api/v1/auth/providers").permitAll()
                .requestMatchers("/api/v1/public/**").permitAll()
                .requestMatchers("/api/v1/heartbeat/**").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/invitations/*").permitAll()
                .anyRequest().authenticated())
            .exceptionHandling(e -> e.authenticationEntryPoint((req, res, ex) -> {
                res.setStatus(401);
                res.setContentType(MediaType.APPLICATION_JSON_VALUE);
                mapper.writeValue(res.getOutputStream(), new ErrorResponse("unauthorized", "Authentication required",
                        MDC.get(RequestIdFilter.MDC_KEY), Instant.now(), null));
            }))
            .addFilterBefore(new TokenAuthenticationFilter(jwt, apiKeys, rateLimiter, props, mapper, sessions),
                    UsernamePasswordAuthenticationFilter.class);

        var registrations = oauthRegistrations(props);
        if (!registrations.isEmpty()) {
            http.oauth2Login(o -> o
                .clientRegistrationRepository(new InMemoryClientRegistrationRepository(registrations))
                .authorizationEndpoint(ae -> ae.baseUri("/api/v1/auth/oauth"))
                .redirectionEndpoint(re -> re.baseUri("/api/v1/auth/oauth/callback/*"))
                .userInfoEndpoint(u -> u.userService(oauthUserService))
                .successHandler(oauthHandler)
                .failureHandler((req, res, ex) -> res.sendRedirect(props.publicBaseUrl() + "/login?error=oauth")));
        }
        return http.build();
    }

    public static List<ClientRegistration> oauthRegistrations(PulseProperties props) {
        List<ClientRegistration> list = new ArrayList<>();
        String redirect = props.publicBaseUrl() + "/api/v1/auth/oauth/callback/{registrationId}";
        var o = props.oauth();
        if (o != null && notBlank(o.googleClientId())) {
            list.add(CommonOAuth2Provider.GOOGLE.getBuilder("google").clientId(o.googleClientId())
                    .clientSecret(o.googleClientSecret()).redirectUri(redirect).scope("openid", "profile", "email").build());
        }
        if (o != null && notBlank(o.githubClientId())) {
            list.add(CommonOAuth2Provider.GITHUB.getBuilder("github").clientId(o.githubClientId())
                    .clientSecret(o.githubClientSecret()).redirectUri(redirect).scope("read:user", "user:email").build());
        }
        return list;
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private CorsConfigurationSource cors(PulseProperties props) {
        CorsConfiguration c = new CorsConfiguration();
        c.setAllowedOrigins(props.allowedOrigins());
        c.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        c.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Pulse-Client", "X-Request-Id", "Idempotency-Key"));
        c.setExposedHeaders(List.of("X-Request-Id"));
        c.setAllowCredentials(true);
        c.setMaxAge(3600L);
        // Public status pages are embeddable from anywhere, without credentials.
        CorsConfiguration pub = new CorsConfiguration();
        pub.addAllowedOriginPattern("*");
        pub.setAllowedMethods(List.of("GET", "POST"));
        pub.setAllowedHeaders(List.of("Content-Type"));
        var src = new UrlBasedCorsConfigurationSource();
        src.registerCorsConfiguration("/api/v1/public/**", pub); // first match wins
        src.registerCorsConfiguration("/api/**", c);
        return src;
    }
}
