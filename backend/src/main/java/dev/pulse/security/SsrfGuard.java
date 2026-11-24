package dev.pulse.security;

import dev.pulse.config.PulseProperties;
import java.net.IDN;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Server-Side Request Forgery protection for every outbound request Pulse makes on a user's behalf
 * (health checks and webhook notifications).
 *
 * <p>Two layers: {@link #validateUrl} rejects bad URLs at configuration time and before each
 * redirect hop; {@link #resolve} is invoked by the HTTP client's DNS resolver at connect time, so
 * the address that is validated is exactly the address that is connected to (no DNS-rebinding
 * window between check and use).
 */
@Component
public class SsrfGuard {
    private static final Set<String> BLOCKED_HOST_SUFFIXES = Set.of("localhost", ".localhost", ".local", ".internal",
            ".localdomain", ".home.arpa", ".svc", ".cluster.local");
    private static final Set<String> BLOCKED_HOSTS = Set.of("metadata", "metadata.google.internal", "instance-data",
            "metadata.azure.com");
    /** Ports frequently abused for spam/pivoting; never allowed for TCP monitors. */
    public static final Set<Integer> TCP_BLOCKED_PORTS = Set.of(0, 19, 25, 465, 587, 2525, 111, 135, 137, 138, 139, 445);

    private final boolean allowPrivate;
    private final Set<Integer> allowedHttpPorts;

    public SsrfGuard(PulseProperties props) {
        this.allowPrivate = props.monitoring().allowPrivateTargets();
        this.allowedHttpPorts = props.monitoring().allowedPorts();
    }

    public static class BlockedDestinationException extends UnknownHostException {
        public BlockedDestinationException(String msg) {
            super(msg);
        }
    }

    /** Validates an http(s) URL syntactically and by policy. Returns the normalized URI. */
    public URI validateUrl(String raw) {
        URI uri;
        try {
            uri = new URI(raw.trim()).normalize();
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid URL");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) throw new IllegalArgumentException("Only http and https URLs are supported");
        if (uri.getRawUserInfo() != null) throw new IllegalArgumentException("Credentials in URLs are not allowed; use headers");
        if (uri.getHost() == null || uri.getHost().isBlank()) throw new IllegalArgumentException("URL must include a host");
        int port = uri.getPort() == -1 ? (scheme.equals("https") ? 443 : 80) : uri.getPort();
        if (!allowPrivate && !allowedHttpPorts.contains(port)) {
            throw new IllegalArgumentException("Port " + port + " is not allowed. Allowed ports: " + allowedHttpPorts);
        }
        validateHostName(uri.getHost());
        return uri;
    }

    public void validateHostName(String rawHost) {
        if (rawHost == null || rawHost.isBlank()) throw new IllegalArgumentException("Destination host is required");
        String host = normalizeHost(rawHost);
        if (allowPrivate) return;
        if (!host.contains(".") && !host.contains(":")) throw new IllegalArgumentException("Fully qualified destination host is required");
        if (BLOCKED_HOSTS.contains(host) || BLOCKED_HOST_SUFFIXES.stream().anyMatch(s -> host.equals(s.replaceFirst("^\\.", "")) || host.endsWith(s))) {
            throw new IllegalArgumentException("Destination host is not allowed");
        }
        // Literal IPs (including decimal/octal/hex encodings, which InetAddress normalizes) are checked directly.
        // Leading-zero octets ("0177.0.0.1") are octal to curl/browsers but decimal to Java. Pulse would
        // connect to the decimal address (no bypass), but such literals are ambiguous; reject them.
        if (host.matches("^[0-9.]+$") && host.matches("(^|.*\\.)0[0-9].*")) {
            throw new IllegalArgumentException("Ambiguous IP address literal (leading zeros) is not allowed");
        }
        if (looksLikeIpLiteral(host)) {
            try {
                InetAddress addr = InetAddress.getByName(host);
                if (isBlocked(addr)) throw new IllegalArgumentException("Destination address is not allowed");
            } catch (UnknownHostException e) {
                throw new IllegalArgumentException("Invalid IP address");
            }
        }
    }

    static String normalizeHost(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        if (h.startsWith("[") && h.endsWith("]")) h = h.substring(1, h.length() - 1);
        if (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        try {
            h = IDN.toASCII(h);
        } catch (Exception ignored) {
            // keep as-is; DNS resolution will fail later
        }
        return h;
    }

    private static boolean looksLikeIpLiteral(String host) {
        return host.contains(":") || host.matches("^[0-9.]+$") || host.matches("(?i)^0x[0-9a-f]+$");
    }

    /** Resolves and validates. Any blocked address in the answer fails the whole resolution. */
    public InetAddress[] resolve(String host) throws UnknownHostException {
        String h = normalizeHost(host);
        if (!allowPrivate) {
            try {
                validateHostName(h);
            } catch (IllegalArgumentException e) {
                throw new BlockedDestinationException(e.getMessage());
            }
        }
        InetAddress[] all = InetAddress.getAllByName(h);
        if (!allowPrivate) {
            for (InetAddress a : all) {
                if (isBlocked(a)) throw new BlockedDestinationException("Destination resolves to a non-public address");
            }
        }
        return all;
    }

    public boolean isAllowPrivate() {
        return allowPrivate;
    }

    public static boolean isBlocked(InetAddress addr) {
        if (addr.isAnyLocalAddress() || addr.isLoopbackAddress() || addr.isLinkLocalAddress()
                || addr.isSiteLocalAddress() || addr.isMulticastAddress()) {
            return true;
        }
        byte[] b = addr.getAddress();
        if (addr instanceof Inet4Address) return isBlockedV4(b);
        if (addr instanceof Inet6Address) {
            int first = b[0] & 0xff;
            if ((first & 0xfe) == 0xfc) return true;                      // fc00::/7 unique local (incl. AWS fd00:ec2::254)
            if (first == 0xfe && (b[1] & 0xc0) == 0xc0) return true;      // fec0::/10 site-local (deprecated)
            boolean prefixZero = true;
            for (int i = 0; i < 10; i++) if (b[i] != 0) { prefixZero = false; break; }
            if (prefixZero && (b[10] & 0xff) == 0xff && (b[11] & 0xff) == 0xff) {   // ::ffff:a.b.c.d mapped
                return isBlockedV4(new byte[]{b[12], b[13], b[14], b[15]});
            }
            boolean allZero12 = true;
            for (int i = 0; i < 12; i++) if (b[i] != 0) { allZero12 = false; break; }
            if (allZero12) return true;                                    // ::/96 IPv4-compatible and ::
            if ((b[0] & 0xff) == 0x00 && (b[1] & 0xff) == 0x64 && (b[2] & 0xff) == 0xff && (b[3] & 0xff) == 0x9b) {
                return isBlockedV4(new byte[]{b[12], b[13], b[14], b[15]}); // 64:ff9b::/96 NAT64
            }
            if ((b[0] & 0xff) == 0x20 && (b[1] & 0xff) == 0x02) {          // 2002::/16 6to4
                return isBlockedV4(new byte[]{b[2], b[3], b[4], b[5]});
            }
            if ((b[0] & 0xff) == 0x20 && (b[1] & 0xff) == 0x01 && b[2] == 0 && b[3] == 0) return true; // 2001::/32 Teredo
            if ((b[0] & 0xff) == 0x20 && (b[1] & 0xff) == 0x01 && (b[2] & 0xff) == 0x0d && (b[3] & 0xff) == 0xb8) return true; // docs
            return false;
        }
        return true;
    }

    private static boolean isBlockedV4(byte[] b) {
        int a0 = b[0] & 0xff, a1 = b[1] & 0xff, a2 = b[2] & 0xff;
        return a0 == 0                                   // 0.0.0.0/8
                || a0 == 10                              // 10/8
                || a0 == 127                             // loopback
                || (a0 == 100 && a1 >= 64 && a1 <= 127)  // 100.64/10 CGNAT
                || (a0 == 169 && a1 == 254)              // link-local incl. 169.254.169.254 metadata
                || (a0 == 172 && a1 >= 16 && a1 <= 31)   // 172.16/12
                || (a0 == 192 && a1 == 0 && a2 == 0)     // 192.0.0/24 IETF
                || (a0 == 192 && a1 == 0 && a2 == 2)     // TEST-NET-1
                || (a0 == 192 && a1 == 88 && a2 == 99)   // 6to4 relay
                || (a0 == 192 && a1 == 168)              // 192.168/16
                || (a0 == 198 && (a1 == 18 || a1 == 19)) // benchmarking
                || (a0 == 198 && a1 == 51 && a2 == 100)  // TEST-NET-2
                || (a0 == 203 && a1 == 0 && a2 == 113)   // TEST-NET-3
                || a0 >= 224;                            // multicast + reserved + broadcast
    }
}
