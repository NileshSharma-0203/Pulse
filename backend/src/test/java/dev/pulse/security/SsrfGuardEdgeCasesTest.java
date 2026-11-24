package dev.pulse.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.pulse.TestProps;
import java.net.InetAddress;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

/** Additional SSRF address classes and URL forms beyond SsrfGuardTest. */
class SsrfGuardEdgeCasesTest {
    private final SsrfGuard guard = new SsrfGuard(TestProps.props(false));

    @ParameterizedTest
    @ValueSource(strings = {"fec0::1", "::ffff:10.1.2.3", "::ffff:192.168.0.1", "::10.0.0.1", "64:ff9b::c0a8:0101", "2002:c0a8:0101::1",
            "2001:0:4136:e378::1", "2001:db8::1", "ff02::1", "100.127.255.254", "192.0.0.8", "198.51.100.7", "203.0.113.1", "240.0.0.1",
            "192.88.99.1"})
    void blocksAdditionalNonPublicRanges(String ip) throws Exception {
        assertThat(SsrfGuard.isBlocked(InetAddress.getByName(ip))).as(ip).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"64:ff9b::808:808", "2002:0808:0808::1", "::ffff:8.8.8.8", "2001:4860:4860::8888", "100.128.0.1", "198.20.0.1"})
    void allowsPublicAddressesInsideSpecialFormats(String ip) throws Exception {
        assertThat(SsrfGuard.isBlocked(InetAddress.getByName(ip))).as(ip).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://0x7f000001/", "http://0177.0.0.1/", "http://[::ffff:7f00:1]/", "http://[fd00::1]/", "http://metadata/",
            "http://instance-data/", "http://foo.svc/", "http://x.cluster.local/", "http://router.home.arpa/", "http://localhost.localdomain/"})
    void rejectsEncodedAndInternalHostForms(String url) {
        assertThatThrownBy(() -> guard.validateUrl(url)).as(url).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsMissingHostsAndNormalisesTrailingDotsAndCase() {
        assertThatThrownBy(() -> guard.validateHostName("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> guard.validateHostName(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> guard.validateUrl("//example.com/x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> guard.validateUrl("http://LocalHost./")).isInstanceOf(IllegalArgumentException.class);
        assertThat(SsrfGuard.normalizeHost("Example.COM.")).isEqualTo("example.com");
        assertThat(SsrfGuard.normalizeHost("[::1]")).isEqualTo("::1");
        assertThat(guard.validateUrl("HTTPS://Example.com:8443/a").getPort()).isEqualTo(8443);
    }

    @Test
    void resolutionOfPublicLiteralsPassesAndAllowPrivateIsExposed() throws Exception {
        assertThat(guard.resolve("8.8.8.8")).hasSize(1);
        assertThat(guard.isAllowPrivate()).isFalse();
        assertThatThrownBy(() -> guard.resolve("10.0.0.1")).isInstanceOf(SsrfGuard.BlockedDestinationException.class);
        assertThatThrownBy(() -> guard.resolve("[::1]")).isInstanceOf(SsrfGuard.BlockedDestinationException.class);
    }
}
