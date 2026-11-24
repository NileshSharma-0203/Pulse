package dev.pulse.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.pulse.TestProps;
import java.net.InetAddress;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SsrfGuardTest {
    private final SsrfGuard guard = new SsrfGuard(TestProps.props(false));

    @ParameterizedTest
    @ValueSource(strings = {
            "127.0.0.1", "127.1.2.3", "10.0.0.5", "172.16.0.1", "172.31.255.255", "192.168.1.1", "169.254.169.254",
            "100.64.0.1", "0.0.0.0", "224.0.0.1", "255.255.255.255", "198.18.0.1", "192.0.2.10",
            "::1", "::", "fe80::1", "fc00::1", "fd00:ec2::254", "::ffff:127.0.0.1", "::ffff:169.254.169.254",
            "64:ff9b::a9fe:a9fe", "2002:7f00:0001::1"})
    void blocksNonPublicAddresses(String ip) throws Exception {
        assertThat(SsrfGuard.isBlocked(InetAddress.getByName(ip))).as(ip).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"8.8.8.8", "1.1.1.1", "93.184.216.34", "172.32.0.1", "2606:4700:4700::1111"})
    void allowsPublicAddresses(String ip) throws Exception {
        assertThat(SsrfGuard.isBlocked(InetAddress.getByName(ip))).as(ip).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://localhost/", "http://LOCALHOST./admin", "http://foo.localhost/", "http://metadata.google.internal/",
            "http://169.254.169.254/latest/meta-data/", "http://[::1]/", "http://127.1/", "http://2130706433/",
            "http://service.internal/", "http://printer.local/", "http://10.0.0.1:8080/"})
    void rejectsInternalUrls(String url) {
        assertThatThrownBy(() -> guard.validateUrl(url)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ftp://example.com/", "file:///etc/passwd", "gopher://example.com", "javascript:alert(1)",
            "http://user:pass@example.com/", "http://example.com:22/", "http:///nohost"})
    void rejectsBadSchemesCredentialsAndPorts(String url) {
        assertThatThrownBy(() -> guard.validateUrl(url)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsNormalPublicUrls() {
        assertThat(guard.validateUrl("https://api.example.com/health?x=1").getHost()).isEqualTo("api.example.com");
        assertThat(guard.validateUrl("http://example.com:8080/").getPort()).isEqualTo(8080);
    }

    @Test
    void resolutionRejectsHostsThatResolveToLoopback() {
        assertThatThrownBy(() -> guard.resolve("localhost")).isInstanceOf(SsrfGuard.BlockedDestinationException.class);
        assertThatThrownBy(() -> guard.resolve("127.0.0.1")).isInstanceOf(SsrfGuard.BlockedDestinationException.class);
    }

    @Test
    void allowPrivateModeIsPermissive() throws Exception {
        SsrfGuard dev = new SsrfGuard(TestProps.props(true));
        assertThat(dev.resolve("127.0.0.1")).isNotEmpty();
        assertThat(dev.validateUrl("http://localhost:9999/").getPort()).isEqualTo(9999);
    }
}
