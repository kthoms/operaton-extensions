/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.regex.Pattern;

/**
 * Configuration of one named WebDAV server. A plain mutable bean so it binds from Spring Boot
 * properties, XML or code; {@link WebdavServer} copies it when the server is registered and
 * validates the copy, so a later change to this object has no effect. The copy reads every
 * setting, secrets included, through the getters exactly once, at that moment: a subclass may
 * override a getter (a vault lookup, say), but the value is not looked up again, so to rotate a
 * secret restart the engine or application, or register the server again. The secrets ({@code
 * password}, {@code bearerToken}) are never part of {@link #toString()}, of an exception message or
 * of a log line, and a call cannot supply or override any connection setting.
 *
 * <p>Authentication is either {@code username} with {@code password} (HTTP Basic, for example a
 * Nextcloud app password) or a {@code bearerToken}. A plain {@code http} base URL is refused unless
 * its host is an IPv4 loopback literal ({@code 127.x.y.z}) or the IPv6 loopback {@code [::1]}, or
 * {@code allowInsecureHttp} is set: credentials would travel unprotected.
 */
public class WebdavServerConfig {

    /** Default limit for {@code webdav-get} and for inbound file variables: 10 MiB. */
    public static final long DEFAULT_MAX_DOWNLOAD_BYTES = 10L * 1024 * 1024;

    /** Default limit for the content {@code webdav-put} uploads: 10 MiB. */
    public static final long DEFAULT_MAX_UPLOAD_BYTES = 10L * 1024 * 1024;

    /** The largest download or upload limit that can be configured; content is held in a byte array. */
    public static final long MAX_BYTES_CEILING = Integer.MAX_VALUE - 16L;

    /** Default cap of the entries one listing inspects. */
    public static final int DEFAULT_MAX_LIST_ENTRIES = 10_000;

    /** Default cap of the bytes of any answer that is not file content (a listing, a multi-status). */
    public static final long DEFAULT_MAX_RESPONSE_BYTES = 8L * 1024 * 1024;

    /** Default nesting limit of the XML answers. */
    public static final int DEFAULT_MAX_XML_DEPTH = 32;

    /** Smallest nesting limit: a listing needs six levels. */
    public static final int MIN_MAX_XML_DEPTH = 8;

    /** Largest nesting limit. */
    public static final int MAX_MAX_XML_DEPTH = 256;

    /** Default number of directory levels a listing may descend at most. */
    public static final int DEFAULT_MAX_LIST_DEPTH = 5;

    /** Largest value of {@code maxListDepth}. */
    public static final int MAX_MAX_LIST_DEPTH = 32;

    /** Default number of redirects one request follows (to the same origin only). */
    public static final int DEFAULT_MAX_REDIRECTS = 3;

    /** Largest value of {@code maxRedirects}. */
    public static final int MAX_MAX_REDIRECTS = 10;

    private static final Pattern LOOPBACK_V4 =
            Pattern.compile("127\\.(?:(?:25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])\\.){2}"
                    + "(?:25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])");

    private String baseUrl;
    private String username;
    private String password;
    private String bearerToken;
    private boolean allowInsecureHttp;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration requestTimeout = Duration.ofSeconds(60);
    private Duration maxCallDuration = Duration.ofMinutes(5);
    private long maxDownloadBytes = DEFAULT_MAX_DOWNLOAD_BYTES;
    private long maxUploadBytes = DEFAULT_MAX_UPLOAD_BYTES;
    private long maxResponseBytes = DEFAULT_MAX_RESPONSE_BYTES;
    private int maxListEntries = DEFAULT_MAX_LIST_ENTRIES;
    private int maxListDepth = DEFAULT_MAX_LIST_DEPTH;
    private int maxXmlDepth = DEFAULT_MAX_XML_DEPTH;
    private int maxRedirects = DEFAULT_MAX_REDIRECTS;

    /**
     * The base URL of the share: every path of a call is relative to it, for example {@code
     * https://cloud.example/remote.php/dav/files/alice/}. Must be absolute, {@code http} or {@code
     * https}, without credentials, query or fragment.
     */
    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = blankToNull(baseUrl);
    }

    /** User name for HTTP Basic authentication. */
    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = blankToNull(username);
    }

    /** Password (or app password) for HTTP Basic authentication; required with {@code username}. */
    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password == null || password.isEmpty() ? null : password;
    }

    /** Bearer token; mutually exclusive with {@code username} and {@code password}. */
    public String getBearerToken() {
        return bearerToken;
    }

    public void setBearerToken(String bearerToken) {
        this.bearerToken = blankToNull(bearerToken);
    }

    /**
     * {@code false} (default): a plain {@code http} base URL is accepted only for a loopback IP
     * literal. {@code true}: accept any {@code http} URL; the credentials then travel unprotected.
     */
    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    /** Time to establish the connection. */
    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /** Deadline of one HTTP request, from sending it to the last byte of the answer. */
    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    /** Deadline of one whole operation, all its requests included; at least {@code requestTimeout}. */
    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
    }

    /** Largest file {@code webdav-get} and the inbound poller load, in bytes. */
    public long getMaxDownloadBytes() {
        return maxDownloadBytes;
    }

    public void setMaxDownloadBytes(long maxDownloadBytes) {
        this.maxDownloadBytes = maxDownloadBytes;
    }

    /** Largest content {@code webdav-put} uploads, in bytes. */
    public long getMaxUploadBytes() {
        return maxUploadBytes;
    }

    public void setMaxUploadBytes(long maxUploadBytes) {
        this.maxUploadBytes = maxUploadBytes;
    }

    /** Largest answer that is not file content (a listing, a multi-status), in bytes. */
    public long getMaxResponseBytes() {
        return maxResponseBytes;
    }

    public void setMaxResponseBytes(long maxResponseBytes) {
        this.maxResponseBytes = maxResponseBytes;
    }

    /** Largest number of entries one {@code webdav-list} inspects (directories it descends into included). */
    public int getMaxListEntries() {
        return maxListEntries;
    }

    public void setMaxListEntries(int maxListEntries) {
        this.maxListEntries = maxListEntries;
    }

    /** Most directory levels one {@code webdav-list} may descend. */
    public int getMaxListDepth() {
        return maxListDepth;
    }

    public void setMaxListDepth(int maxListDepth) {
        this.maxListDepth = maxListDepth;
    }

    /** Deepest element nesting accepted in an XML answer. */
    public int getMaxXmlDepth() {
        return maxXmlDepth;
    }

    public void setMaxXmlDepth(int maxXmlDepth) {
        this.maxXmlDepth = maxXmlDepth;
    }

    /** Redirects one request follows; a redirect to another scheme, host or port is always refused. */
    public int getMaxRedirects() {
        return maxRedirects;
    }

    public void setMaxRedirects(int maxRedirects) {
        this.maxRedirects = maxRedirects;
    }

    /**
     * An independent copy of all settings, secrets included; for the server's own use only. Every
     * value is read through its getter, so a subclass that overrides a getter is honoured.
     */
    WebdavServerConfig copy() {
        WebdavServerConfig copy = copyWithoutSecrets();
        copy.setPassword(getPassword());
        copy.setBearerToken(getBearerToken());
        return copy;
    }

    /**
     * An independent copy without {@code password} and {@code bearerToken}. The secret getters are
     * not called, so a lookup behind them does not run for the public view.
     */
    WebdavServerConfig copyWithoutSecrets() {
        WebdavServerConfig copy = new WebdavServerConfig();
        copy.setBaseUrl(getBaseUrl());
        copy.setUsername(getUsername());
        copy.setAllowInsecureHttp(isAllowInsecureHttp());
        copy.setConnectTimeout(getConnectTimeout());
        copy.setRequestTimeout(getRequestTimeout());
        copy.setMaxCallDuration(getMaxCallDuration());
        copy.setMaxDownloadBytes(getMaxDownloadBytes());
        copy.setMaxUploadBytes(getMaxUploadBytes());
        copy.setMaxResponseBytes(getMaxResponseBytes());
        copy.setMaxListEntries(getMaxListEntries());
        copy.setMaxListDepth(getMaxListDepth());
        copy.setMaxXmlDepth(getMaxXmlDepth());
        copy.setMaxRedirects(getMaxRedirects());
        return copy;
    }

    /**
     * Checks the configuration; throws {@link WebdavConnectorException} naming the server and the
     * property, never the value.
     *
     * @return the validated base URI, always ending in {@code /}
     */
    URI validate(String serverName) {
        String where = "WebDAV server '" + serverName + "': ";
        URI base = parseBaseUrl(where, getBaseUrl());
        String username = getUsername();
        String password = getPassword();
        String bearerToken = getBearerToken();
        if (bearerToken != null && (username != null || password != null)) {
            throw new WebdavConnectorException(
                    where + "bearer-token and username/password are mutually exclusive, use one of them");
        }
        if (bearerToken == null) {
            if (username == null || password == null) {
                throw new WebdavConnectorException(where + "set username and password, or bearer-token");
            }
            if (username.indexOf(':') >= 0) {
                throw new WebdavConnectorException(where + "username must not contain ':' (HTTP Basic)");
            }
        } else if (hasControlCharacter(bearerToken) || bearerToken.indexOf(' ') >= 0) {
            throw new WebdavConnectorException(where + "bearer-token must not contain spaces or control characters");
        }
        if ("http".equals(base.getScheme()) && !isAllowInsecureHttp() && !isLoopbackLiteral(base.getHost())) {
            throw new WebdavConnectorException(where + "base-url uses plain http, which would send the credentials "
                    + "unprotected: use https (plain http is accepted only for a loopback IP literal such as "
                    + "127.0.0.1 or [::1], or with allow-insecure-http=true)");
        }
        checkPositive(where, "connect-timeout", getConnectTimeout());
        checkPositive(where, "request-timeout", getRequestTimeout());
        checkPositive(where, "max-call-duration", getMaxCallDuration());
        if (getMaxCallDuration().compareTo(getRequestTimeout()) < 0) {
            throw new WebdavConnectorException(
                    where + "max-call-duration must be at least request-timeout, one request may take that long");
        }
        checkRange(where, "max-download-bytes", getMaxDownloadBytes(), 1, MAX_BYTES_CEILING);
        checkRange(where, "max-upload-bytes", getMaxUploadBytes(), 1, MAX_BYTES_CEILING);
        checkRange(where, "max-response-bytes", getMaxResponseBytes(), 1024, MAX_BYTES_CEILING);
        checkRange(where, "max-list-entries", getMaxListEntries(), 1, Integer.MAX_VALUE);
        checkRange(where, "max-list-depth", getMaxListDepth(), 1, MAX_MAX_LIST_DEPTH);
        checkRange(where, "max-xml-depth", getMaxXmlDepth(), MIN_MAX_XML_DEPTH, MAX_MAX_XML_DEPTH);
        checkRange(where, "max-redirects", getMaxRedirects(), 0, MAX_MAX_REDIRECTS);
        return base;
    }

    private static URI parseBaseUrl(String where, String baseUrl) {
        if (baseUrl == null) {
            throw new WebdavConnectorException(where + "base-url is required");
        }
        URI uri;
        try {
            uri = new URI(baseUrl);
        } catch (URISyntaxException e) {
            throw new WebdavConnectorException(where + "base-url is not a valid URL");
        }
        String scheme = uri.getScheme();
        if (!uri.isAbsolute() || scheme == null || !(scheme.equals("http") || scheme.equals("https"))) {
            throw new WebdavConnectorException(where + "base-url must be an absolute http or https URL");
        }
        if (uri.getRawUserInfo() != null) {
            throw new WebdavConnectorException(
                    where + "base-url must not contain credentials: use username and password, or bearer-token");
        }
        if (uri.getHost() == null || uri.getHost().isEmpty()) {
            throw new WebdavConnectorException(where + "base-url has no host");
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new WebdavConnectorException(where + "base-url must not contain a query or a fragment");
        }
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        if (!path.endsWith("/")) {
            path = path + "/";
        }
        try {
            return new URI(scheme, null, uri.getHost(), uri.getPort(), null, null, null)
                    .resolve(path.startsWith("/") ? path : "/" + path);
        } catch (URISyntaxException e) {
            throw new WebdavConnectorException(where + "base-url is not a valid URL");
        }
    }

    /** Whether the host (as {@link URI#getHost()} returns it) is an IPv4 loopback literal or {@code [::1]}. */
    static boolean isLoopbackLiteral(String host) {
        return host != null && (LOOPBACK_V4.matcher(host).matches() || host.equals("[::1]"));
    }

    private static boolean hasControlCharacter(String text) {
        return text.chars().anyMatch(c -> c < 0x20 || c == 0x7f);
    }

    private static void checkPositive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new WebdavConnectorException(where + property + " must be a positive duration");
        }
    }

    private static void checkRange(String where, String property, long value, long min, long max) {
        if (value < min || value > max) {
            throw new WebdavConnectorException(
                    where + property + " must be between " + min + " and " + max + ", was " + value);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        return "WebdavServerConfig[auth=" + (bearerToken != null ? "bearer" : password != null ? "basic" : "none")
                + ", allowInsecureHttp=" + allowInsecureHttp + "]";
    }
}
