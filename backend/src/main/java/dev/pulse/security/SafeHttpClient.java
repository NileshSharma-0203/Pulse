package dev.pulse.security;

import dev.pulse.config.PulseProperties;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.util.Timeout;
import org.springframework.stereotype.Component;

/**
 * The only HTTP client allowed to talk to user-supplied destinations. DNS goes through
 * {@link SafeDnsResolver}; redirects, retries, cookies and connection reuse are disabled (redirects
 * are followed manually with per-hop validation). It never uses JVM proxy settings.
 */
@Component
public class SafeHttpClient {
    public static final String USER_AGENT = "PulseMonitor/1.0";

    private final CloseableHttpClient client;
    private final SafeDnsResolver dns;
    private final PoolingHttpClientConnectionManager cm;

    public SafeHttpClient(SsrfGuard guard, PulseProperties props) {
        this.dns = new SafeDnsResolver(guard);
        this.cm = PoolingHttpClientConnectionManagerBuilder.create()
                .setDnsResolver(dns)
                .setMaxConnTotal(512)
                .setMaxConnPerRoute(Math.max(1, props.monitoring().perHostConcurrency()))
                .setDefaultConnectionConfig(ConnectionConfig.custom()
                        .setConnectTimeout(Timeout.ofSeconds(10))
                        .setSocketTimeout(Timeout.ofSeconds(30))
                        .build())
                .build();
        this.client = HttpClients.custom()
                .setConnectionManager(cm)
                .disableRedirectHandling()
                .disableAutomaticRetries()
                .disableCookieManagement()
                .disableAuthCaching()
                .setConnectionReuseStrategy((req, res, ctx) -> false)
                .setUserAgent(USER_AGENT)
                .setDefaultRequestConfig(RequestConfig.custom().setResponseTimeout(Timeout.ofSeconds(30)).build())
                .build();
    }

    public CloseableHttpClient client() {
        return client;
    }

    public SafeDnsResolver dns() {
        return dns;
    }

    @PreDestroy
    void close() throws IOException {
        client.close();
        cm.close();
    }

    public static RequestConfig requestConfig(int timeoutMs) {
        return RequestConfig.custom().setResponseTimeout(timeoutMs, TimeUnit.MILLISECONDS).build();
    }
}
