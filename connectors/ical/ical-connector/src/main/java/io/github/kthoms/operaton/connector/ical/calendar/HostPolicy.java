/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.calendar;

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
 * explicitly allowed. Adapted from the host policy of the DocuSign connector of this repository. Immutable and
 * thread-safe.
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
     * Refuses a host whose addresses are internal: loopback, link-local (which holds the cloud metadata address
     * 169.254.169.254), site-local, unique-local (fc00::/7), carrier-grade NAT (100.64.0.0/10), "this network",
     * multicast, reserved. An IPv6 address that embeds an IPv4 one (IPv4-mapped, IPv4-compatible, NAT64
     * {@code 64:ff9b::/96}, 6to4 {@code 2002::/16}) is judged by the IPv4 rules on the embedded address. Other
     * transition forms (Teredo and the like) are judged as plain IPv6 addresses. A name on the list that a DNS answer points to such an address would otherwise reach services behind
     * the firewall. Exempt is a host that the list names as an IPv4 address or as {@code localhost}, because then
     * calling it is the configured intent. The check resolves the name once; the connection resolves it again, so a
     * DNS answer that changes between the two is not caught (see the README).
     *
     * @throws IcalOperationException for an internal address or a name that cannot be resolved
     */
    void requireRoutable(URI uri) {
        String host = uri.getHost();
        if (host == null || namedAsInternal(host.toLowerCase(Locale.ROOT))) {
            return;
        }
        InetAddress[] addresses;
        try {
            addresses = resolver.resolve(host);
        } catch (UnknownHostException e) {
            throw new IcalOperationException(
                    "The host '%s' cannot be resolved".formatted(clean(host)),
                    new IcalOperationException.LibraryFailure(e));
        }
        for (InetAddress address : addresses) {
            if (internal(address)) {
                throw new IcalOperationException(
                        "The host '%s' resolves to an internal address (loopback, link-local, private or metadata range): list it by its IP address or as 'localhost' in allowedHosts if the connector is meant to call it"
                                .formatted(clean(host)));
            }
        }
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
     * Whether an address is internal, judged on its raw bytes. An IPv6 address that embeds an IPv4 address (IPv4-mapped
     * {@code ::ffff:a.b.c.d}, IPv4-compatible {@code ::a.b.c.d}, NAT64 {@code 64:ff9b::/96}, 6to4 {@code 2002::/16})
     * is judged by the IPv4 rules on the embedded address, so a name cannot reach an internal host through one of
     * those forms.
     */
    private static boolean internal(InetAddress address) {
        byte[] b = address.getAddress();
        if (b.length == 4) {
            return internalV4(b[0] & 0xff, b[1] & 0xff);
        }
        boolean zeroPrefix = true;
        for (int i = 0; i < 10; i++) {
            zeroPrefix &= b[i] == 0;
        }
        int embedded = -1;
        if (zeroPrefix && (b[10] & 0xff) == 0xff && (b[11] & 0xff) == 0xff) {
            embedded = 12; // IPv4-mapped
        } else if (zeroPrefix && b[10] == 0 && b[11] == 0) {
            if (b[12] == 0 && b[13] == 0 && b[14] == 0 && (b[15] == 0 || b[15] == 1)) {
                return true; // unspecified and loopback
            }
            embedded = 12; // IPv4-compatible
        } else if (b[0] == 0 && (b[1] & 0xff) == 0x64 && (b[2] & 0xff) == 0xff && (b[3] & 0xff) == 0x9b) {
            boolean nat64 = true;
            for (int i = 4; i < 12; i++) {
                nat64 &= b[i] == 0;
            }
            if (nat64) {
                embedded = 12;
            }
        } else if ((b[0] & 0xff) == 0x20 && b[1] == 0x02) {
            embedded = 2; // 6to4
        }
        if (embedded >= 0 && internalV4(b[embedded] & 0xff, b[embedded + 1] & 0xff)) {
            return true;
        }
        int first = b[0] & 0xff;
        int second = b[1] & 0xff;
        return first == 0xff // multicast
                || (first & 0xfe) == 0xfc // unique-local fc00::/7
                || (first == 0xfe && (second & 0xc0) == 0x80) // link-local fe80::/10
                || (first == 0xfe && (second & 0xc0) == 0xc0); // site-local fec0::/10 (deprecated)
    }

    private static boolean internalV4(int first, int second) {
        return first == 0 // this network
                || first == 10
                || first == 127
                || (first == 169 && second == 254) // link-local, the metadata address
                || (first == 172 && second >= 16 && second <= 31)
                || (first == 192 && second == 168)
                || (first == 100 && second >= 64 && second <= 127) // carrier-grade NAT
                || first >= 224; // multicast and reserved
    }

    /**
     * Parses and validates one allow-list entry: {@code host}, {@code host:port}, {@code *.suffix} or
     * {@code *.suffix:port}.
     *
     * @throws IcalOperationException for a scheme, a path, a wildcard elsewhere, a suffix with fewer than two labels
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
                throw new IcalOperationException(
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
            throw new IcalOperationException(
                    "allowedHosts entry '%s' is too broad: '*.suffix' needs a suffix of at least two labels such as '*.example.com'"
                            .formatted(printable));
        }
        return new Pattern(wildcard, host, port);
    }

    private static IcalOperationException invalid(String printable) {
        return new IcalOperationException(
                "allowedHosts entry '%s' is neither a host name nor '*.suffix', each with an optional ':port' (no scheme or path)"
                        .formatted(printable));
    }

    /**
     * Parses {@code url} and checks it: https (http only when allowed, {@code webcal} is read as https), no user
     * info, a host on the list.
     *
     * @return the URI with the scheme {@code https} or {@code http}
     * @throws IcalOperationException when the URL is not acceptable; the message never contains the URL, because a
     *     calendar URL can carry a secret token
     */
    URI require(String url) {
        if (patterns.isEmpty()) {
            throw new IcalOperationException(
                    "Downloads are switched off: configure allowedHosts (allowed-hosts) with the hosts the connector may call");
        }
        URI uri;
        try {
            uri = new URI(url.trim());
        } catch (URISyntaxException e) {
            throw new IcalOperationException("The URL is not valid", new IcalOperationException.LibraryFailure(e));
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (scheme.equals("webcal")) {
            try {
                uri = new URI("https", uri.getRawAuthority(), uri.getRawPath(), uri.getRawQuery(), null);
            } catch (URISyntaxException e) {
                throw new IcalOperationException("The URL is not valid", new IcalOperationException.LibraryFailure(e));
            }
            scheme = "https";
        }
        if (!(scheme.equals("https") || (allowInsecureHttp && scheme.equals("http")))) {
            throw new IcalOperationException(
                    "The URL must use https%s (or webcal)".formatted(allowInsecureHttp ? " or http" : ""));
        }
        if (uri.getRawUserInfo() != null) {
            throw new IcalOperationException("The URL must not carry user info (user:password@)");
        }
        String host = uri.getHost();
        if (host == null || !isAllowed(host)) {
            throw new IcalOperationException(
                    "The host '%s' is not in allowedHosts".formatted(host == null ? "none" : clean(host)));
        }
        int port = effectivePort(uri);
        if (!isAllowed(host, port, scheme)) {
            throw new IcalOperationException(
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

    /**
     * Whether {@code host} is a loopback name or address ({@code localhost}, {@code 127.x.y.z}, {@code [::1]}): the
     * only hosts to which credentials may go over http, because the traffic does not leave the machine.
     */
    static boolean isLoopback(String host) {
        if (host == null) {
            return false;
        }
        String h = host.toLowerCase(Locale.ROOT);
        return h.equals("localhost")
                || h.equals("[::1]")
                || h.matches(
                        "127\\.(25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.(25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.(25[0-5]|2[0-4]\\d|1?\\d?\\d)");
    }

    /** A host for a message: cut and without control characters. */
    static String clean(String host) {
        String text = host.replaceAll("\\p{Cc}", "?");
        return text.length() <= 100 ? text : text.substring(0, 97) + "...";
    }
}
