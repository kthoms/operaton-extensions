/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.feed;

import io.github.kthoms.operaton.connector.rss.RssConnectorException;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;

/**
 * The allow-list for every host a download may call (SSRF guard). A pattern is an exact host name or {@code *.suffix},
 * which matches any host name under that suffix but not the suffix itself (the suffix needs two labels: {@code *.com}
 * is refused), each with an optional {@code :port}. Without a port a pattern allows only the default port of the
 * scheme (443 for https, 80 for http); with a port, only that port. Plain {@code http} is accepted only when
 * explicitly allowed. Adapted from the host policy of the iCalendar connector of this repository (self-contained
 * extensions share no code). Immutable and thread-safe.
 */
final class HostPolicy {

    private final List<Pattern> patterns;
    private final boolean allowInsecureHttp;
    private final Resolver resolver;

    /** Resolves a host name to all its addresses; a seam for tests. */
    @FunctionalInterface
    interface Resolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    /** One validated entry of the allow-list. */
    record Pattern(boolean wildcard, String host, Integer port) {}

    /** @param patterns the lower-case patterns of {@link Settings#allowedHosts()}, validated here */
    HostPolicy(List<String> patterns, boolean allowInsecureHttp) {
        this(patterns, allowInsecureHttp, InetAddress::getAllByName);
    }

    HostPolicy(List<String> patterns, boolean allowInsecureHttp, Resolver resolver) {
        this.patterns = patterns.stream().map(HostPolicy::parsePattern).toList();
        this.allowInsecureHttp = allowInsecureHttp;
        this.resolver = resolver;
    }

    /**
     * Resolves {@code host} once and returns its addresses, after checking every one of them: the HTTP client connects
     * to exactly these addresses (it resolves through this method), so the check and the connection use the same DNS
     * answer and a name cannot be pointed elsewhere in between (DNS rebinding). Refused are internal addresses (see
     * {@link #internal(InetAddress)}). Exempt is a host that the allow-list names as an IPv4 address or as {@code
     * localhost}, because then calling it is the configured intent.
     *
     * @param host the host name or address literal of the request
     * @return the addresses to connect to, all checked
     * @throws RssConnectorException for an internal address, a host that is not allowed, or a name that cannot be
     *     resolved
     */
    InetAddress[] resolveChecked(String host) {
        if (host == null || !isAllowed(host)) {
            throw new RssConnectorException(
                    "The host '%s' is not in allowedHosts".formatted(host == null ? "none" : clean(host)));
        }
        InetAddress[] addresses;
        try {
            addresses = resolver.resolve(host);
        } catch (UnknownHostException e) {
            throw new RssConnectorException(
                    "The host '%s' cannot be resolved".formatted(clean(host)),
                    new RssConnectorException.LibraryFailure(e));
        }
        if (addresses == null || addresses.length == 0) {
            throw new RssConnectorException("The host '%s' cannot be resolved".formatted(clean(host)));
        }
        if (namedAsInternal(host.toLowerCase(Locale.ROOT))) {
            return addresses.clone();
        }
        for (InetAddress address : addresses) {
            if (internal(address)) {
                throw new RssConnectorException(
                        "The host '%s' resolves to an internal address (loopback, link-local, private, reserved or metadata range): list it by its IPv4 address or as 'localhost' in allowedHosts if the connector is meant to call it"
                                .formatted(clean(host)));
            }
        }
        return addresses.clone();
    }

    private boolean namedAsInternal(String lowerHost) {
        for (Pattern pattern : patterns) {
            if (!pattern.wildcard()
                    && pattern.host().equals(lowerHost)
                    && (lowerHost.equals("localhost") || lowerHost.matches("\\d{1,3}(\\.\\d{1,3}){3}"))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether an address is not on the public internet, judged on its raw bytes.
     *
     * <p>IPv4: this network 0/8, private 10/8, 172.16/12 and 192.168/16, carrier-grade NAT 100.64/10, loopback 127/8,
     * link-local 169.254/16 (with the cloud metadata address 169.254.169.254), IETF protocol assignments 192.0.0/24,
     * the documentation ranges 192.0.2/24, 198.51.100/24 and 203.0.113/24, benchmarking 198.18/15, multicast 224/4 and
     * reserved 240/4 (with the broadcast address).
     *
     * <p>IPv6: unspecified and loopback, discard-only 100::/64, documentation 2001:db8::/32, unique-local fc00::/7,
     * link-local fe80::/10, site-local fec0::/10 and multicast ff00::/8; the local-use NAT64 prefix 64:ff9b:1::/48 as a
     * whole. Addresses that carry an IPv4 address are judged by the IPv4 rules on it: IPv4-mapped {@code
     * ::ffff:a.b.c.d}, IPv4-compatible {@code ::a.b.c.d}, NAT64 {@code 64:ff9b::/96}, 6to4 {@code 2002::/16} (bytes 2
     * to 5) and Teredo {@code 2001::/32} (the server address in bytes 4 to 7 and the client address, inverted, in
     * bytes 12 to 15; either internal refuses).
     *
     * @param address the address
     * @return {@code true} if it is internal
     */
    static boolean internal(InetAddress address) {
        byte[] b = address.getAddress();
        if (b.length == 4) {
            return internalV4(b[0] & 0xff, b[1] & 0xff, b[2] & 0xff);
        }
        int[] u = new int[16];
        for (int i = 0; i < 16; i++) {
            u[i] = b[i] & 0xff;
        }
        if (zero(u, 0, 8) && u[8] == 0xff && u[9] == 0xff && u[10] == 0 && u[11] == 0) {
            return internalV4(u[12], u[13], u[14]); // IPv4-translated ::ffff:0:a.b.c.d
        }
        if (u[0] == 0x20 && u[1] == 0x01 && u[2] == 0x00) {
            int g = u[3];
            if ((g & 0xf0) == 0x10 || (g & 0xf0) == 0x20) {
                return true; // ORCHID 2001:10::/28 and ORCHIDv2 2001:20::/28
            }
            if (g == 0x02 && u[4] == 0 && u[5] == 0) {
                return true; // benchmarking 2001:2::/48
            }
        }
        if (zero(u, 0, 10)) {
            if (u[10] == 0xff && u[11] == 0xff) {
                return internalV4(u[12], u[13], u[14]); // IPv4-mapped
            }
            if (u[10] == 0 && u[11] == 0) {
                if (zero(u, 12, 15) && (u[15] == 0 || u[15] == 1)) {
                    return true; // unspecified and loopback
                }
                return internalV4(u[12], u[13], u[14]); // IPv4-compatible
            }
        }
        if (u[0] == 0x00 && u[1] == 0x64 && u[2] == 0xff && u[3] == 0x9b) {
            if (zero(u, 4, 12)) {
                return internalV4(u[12], u[13], u[14]); // NAT64 well-known prefix
            }
            if (u[4] == 0x00 && u[5] == 0x01) {
                return true; // local-use NAT64 64:ff9b:1::/48
            }
        }
        if (u[0] == 0x20 && u[1] == 0x02) {
            return internalV4(u[2], u[3], u[4]); // 6to4
        }
        if (u[0] == 0x20 && u[1] == 0x01 && u[2] == 0x00 && u[3] == 0x00) {
            // Teredo: server address, and the client address stored inverted
            return internalV4(u[4], u[5], u[6]) || internalV4(u[12] ^ 0xff, u[13] ^ 0xff, u[14] ^ 0xff);
        }
        if (u[0] == 0x20 && u[1] == 0x01 && u[2] == 0x0d && u[3] == 0xb8) {
            return true; // documentation 2001:db8::/32
        }
        if (u[0] == 0x01 && u[1] == 0x00 && zero(u, 2, 8)) {
            return true; // discard-only 100::/64
        }
        return u[0] == 0xff // multicast
                || (u[0] & 0xfe) == 0xfc // unique-local fc00::/7
                || (u[0] == 0xfe && (u[1] & 0xc0) == 0x80) // link-local fe80::/10
                || (u[0] == 0xfe && (u[1] & 0xc0) == 0xc0); // site-local fec0::/10 (deprecated)
    }

    private static boolean zero(int[] u, int from, int to) {
        for (int i = from; i < to; i++) {
            if (u[i] != 0) {
                return false;
            }
        }
        return true;
    }

    private static boolean internalV4(int first, int second, int third) {
        return first == 0 // this network
                || first == 10
                || first == 127
                || (first == 169 && second == 254) // link-local, the metadata address
                || (first == 172 && second >= 16 && second <= 31)
                || (first == 192 && second == 168)
                || (first == 100 && second >= 64 && second <= 127) // carrier-grade NAT
                || (first == 192 && second == 0 && third == 0) // IETF protocol assignments
                || (first == 192 && second == 0 && third == 2) // TEST-NET-1
                || (first == 192 && second == 88 && third == 99) // 6to4 relay anycast (deprecated)
                || (first == 198 && (second == 18 || second == 19)) // benchmarking
                || (first == 198 && second == 51 && third == 100) // TEST-NET-2
                || (first == 203 && second == 0 && third == 113) // TEST-NET-3
                || first >= 224; // multicast 224/4, reserved 240/4 and broadcast
    }

    /**
     * Parses and validates one allow-list entry: {@code host}, {@code host:port}, {@code *.suffix} or
     * {@code *.suffix:port}.
     *
     * @throws RssConnectorException for a scheme, a path, a wildcard elsewhere, a suffix with fewer than two labels
     *     or a port outside 1 to 65535
     */
    static Pattern parsePattern(String pattern) {
        String printable = pattern.chars().anyMatch(Character::isISOControl) ? "<control characters>" : pattern;
        String hostPart = pattern;
        Integer port = null;
        int colon = pattern.indexOf(':');
        if (colon >= 0) {
            hostPart = pattern.substring(0, colon);
            String portText = pattern.substring(colon + 1);
            if (portText.isEmpty() || portText.length() > 5 || !portText.chars().allMatch(c -> c >= '0' && c <= '9')) {
                throw invalid(printable);
            }
            port = Integer.parseInt(portText);
            if (port < 1 || port > 65535) {
                throw new RssConnectorException(
                        "allowedHosts entry '%s' has a port outside 1 to 65535".formatted(printable));
            }
        }
        boolean wildcard = hostPart.startsWith("*.");
        String host = wildcard ? hostPart.substring(2) : hostPart;
        if (host.isEmpty()
                || host.contains("*")
                || host.contains("/")
                || host.contains(":")
                || host.chars().anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))) {
            throw invalid(printable);
        }
        if (wildcard && host.indexOf('.') <= 0) {
            throw new RssConnectorException(
                    "allowedHosts entry '%s' is too broad: '*.suffix' needs a suffix of at least two labels such as '*.example.com'"
                            .formatted(printable));
        }
        return new Pattern(wildcard, host, port);
    }

    private static RssConnectorException invalid(String printable) {
        return new RssConnectorException(
                "allowedHosts entry '%s' is neither a host name nor '*.suffix', each with an optional ':port' (no scheme or path)"
                        .formatted(printable));
    }

    /**
     * Parses {@code url} and checks it: https (http only when allowed), no user info, a host and port on the list.
     *
     * @return the URI with the scheme {@code https} or {@code http}
     * @throws RssConnectorException when the URL is not acceptable; the message never contains the URL, because a
     *     feed URL can carry a secret token
     */
    URI require(String url) {
        if (patterns.isEmpty()) {
            throw new RssConnectorException(
                    "Downloads are switched off: configure allowedHosts (allowed-hosts) with the hosts the connector may call");
        }
        URI uri;
        try {
            uri = new URI(url.trim());
        } catch (URISyntaxException e) {
            throw new RssConnectorException("The URL is not valid", new RssConnectorException.LibraryFailure(e));
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!(scheme.equals("https") || (allowInsecureHttp && scheme.equals("http")))) {
            throw new RssConnectorException("The URL must use https%s".formatted(allowInsecureHttp ? " or http" : ""));
        }
        if (uri.getRawUserInfo() != null) {
            throw new RssConnectorException("The URL must not carry user info (user:password@)");
        }
        String host = uri.getHost();
        if (host == null || !isAllowed(host)) {
            throw new RssConnectorException(
                    "The host '%s' is not in allowedHosts".formatted(host == null ? "none" : clean(host)));
        }
        int port = effectivePort(uri);
        if (!isAllowed(host, port, scheme)) {
            throw new RssConnectorException(
                    "The port %d of the host '%s' is not in allowedHosts (without a port only %d is allowed; list 'host:port' for another)"
                            .formatted(port, clean(host), defaultPort(scheme)));
        }
        return uri;
    }

    /** The port of the URI, or the default of its scheme. */
    static int effectivePort(URI uri) {
        return uri.getPort() >= 0 ? uri.getPort() : defaultPort(uri.getScheme().toLowerCase(Locale.ROOT));
    }

    private static int defaultPort(String scheme) {
        return scheme.equals("http") ? 80 : 443;
    }

    /** Whether {@code host} on {@code port} with {@code scheme} matches a pattern, with the port rule. */
    boolean isAllowed(String host, int port, String scheme) {
        String h = host.toLowerCase(Locale.ROOT);
        for (Pattern pattern : patterns) {
            if (matches(pattern, h) && port == (pattern.port() == null ? defaultPort(scheme) : pattern.port())) {
                return true;
            }
        }
        return false;
    }

    /** Whether {@code host} matches a pattern, whatever the port. */
    boolean isAllowed(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        for (Pattern pattern : patterns) {
            if (matches(pattern, h)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matches(Pattern pattern, String lowerHost) {
        if (pattern.wildcard()) {
            String suffix = "." + pattern.host();
            return lowerHost.length() > suffix.length() && lowerHost.endsWith(suffix);
        }
        return lowerHost.equals(pattern.host());
    }

    /** A host for a message: cut and without control characters. */
    static String clean(String host) {
        String text = host.replaceAll("\\p{Cc}", "?");
        return text.length() <= 100 ? text : text.substring(0, 97) + "...";
    }
}
