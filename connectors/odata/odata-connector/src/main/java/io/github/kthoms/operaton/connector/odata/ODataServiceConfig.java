/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Configuration of one named OData v4 service: where it lives, how to authenticate, and the
 * transport settings. A plain mutable bean so it binds from Spring Boot properties, XML or code;
 * {@link ODataRegistry} validates it at startup and never mutates it afterwards.
 *
 * <p>Authentication ({@link #getAuthentication()}):
 *
 * <ul>
 *   <li>{@code none}: no credentials (a service behind a gateway that authenticates the network).
 *   <li>{@code basic}: {@code username} and {@code password} (SAP Gateway, on-premise services).
 *   <li>{@code bearer}: a fixed {@code token}, sent as {@code Authorization: Bearer}.
 *   <li>{@code oauth2-client-credentials}: {@code token-url}, {@code client-id}, {@code
 *       client-secret} and optionally {@code scope} (Dynamics 365 and SharePoint through Microsoft
 *       Entra ID: {@code scope=https://<org>.crm.dynamics.com/.default}; SAP BTP through XSUAA). The
 *       access token is cached until shortly before it expires and requested anew once after an
 *       HTTP 401.
 * </ul>
 *
 * <p>Passwords, tokens and secrets are only read from configuration, never from a process
 * variable, and they do not appear in {@link #toString()}, logs or exception messages.
 */
public class ODataServiceConfig {

    private static final Logger LOG = LoggerFactory.getLogger(ODataServiceConfig.class);

    /** Value of {@link #getAuthentication()}: no credentials. */
    public static final String AUTH_NONE = "none";
    /** Value of {@link #getAuthentication()}: HTTP basic authentication. */
    public static final String AUTH_BASIC = "basic";
    /** Value of {@link #getAuthentication()}: a fixed bearer token. */
    public static final String AUTH_BEARER = "bearer";
    /** Value of {@link #getAuthentication()}: OAuth 2.0 client credentials grant. */
    public static final String AUTH_OAUTH2 = "oauth2-client-credentials";

    /** Value of {@link #getTokenClientAuthentication()}: client id and secret in the form body. */
    public static final String CLIENT_AUTH_POST = "client-secret-post";
    /** Value of {@link #getTokenClientAuthentication()}: client id and secret as HTTP basic authentication. */
    public static final String CLIENT_AUTH_BASIC = "client-secret-basic";

    /** Default for {@link #getStringVariableLimit()}: what Operaton's Oracle schema (NVARCHAR2(2000)) stores. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;
    /** Largest accepted {@link #getStringVariableLimit()}: the VARCHAR(4000) of the other databases. */
    public static final int MAX_STRING_VARIABLE_LIMIT = 4000;
    /** Default for {@link #getMaxResults()}. */
    public static final int DEFAULT_MAX_RESULTS = 1000;
    /** Largest accepted {@link #getMaxResults()}. */
    public static final int MAX_MAX_RESULTS = 100_000;

    /** The longest any configured duration may be: below the engine's default job lock time (5 minutes). */
    static final Duration MAX_DURATION = Duration.ofMinutes(4);

    /** Header names that the connector sets itself or that would change what a call means. */
    private static final Set<String> RESERVED_HEADERS = Set.of(
            "authorization",
            "proxy-authorization",
            "cookie",
            "host",
            "content-length",
            "content-type",
            "accept",
            "if-match",
            "if-none-match",
            "prefer",
            "odata-version",
            "odata-maxversion",
            "x-csrf-token",
            "x-http-method",
            "x-http-method-override",
            "transfer-encoding",
            "connection");

    private static final Pattern HEADER_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9-]{0,63}");

    private String serviceRoot;
    private String authentication;
    private String username;
    private String password;
    private String token;
    private String tokenUrl;
    private String clientId;
    private String clientSecret;
    private String scope;
    private String tokenClientAuthentication = CLIENT_AUTH_POST;
    private boolean csrfProtection;
    private Map<String, String> headers = new LinkedHashMap<>();
    private Integer maxPageSize;
    private int maxResults = DEFAULT_MAX_RESULTS;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration requestTimeout = Duration.ofSeconds(30);
    private Duration maxCallDuration = Duration.ofMinutes(3);
    private boolean maxCallDurationSet;
    private Duration operationTimeoutAlias;
    private int maxRetries = 3;
    private Duration retryDelay = Duration.ofSeconds(1);
    private Duration maxRetryWait = Duration.ofSeconds(30);
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;

    /**
     * The service root URL, the part below which entity sets, actions and functions live: for example
     * {@code https://api.acme.example/sap/opu/odata4/sap/api_sales_order/srvd_a2x/sap/salesorder/0001},
     * {@code https://acme.crm.dynamics.com/api/data/v9.2} or the root of a SharePoint OData v4
     * endpoint. Required. It must be https, or http to a loopback host (local stubs and tests).
     */
    public String getServiceRoot() {
        return serviceRoot;
    }

    public void setServiceRoot(String serviceRoot) {
        this.serviceRoot = trimSlash(serviceRoot);
    }

    /** {@code none}, {@code basic}, {@code bearer} or {@code oauth2-client-credentials}; required. */
    public String getAuthentication() {
        return authentication;
    }

    public void setAuthentication(String authentication) {
        this.authentication = blankToNull(authentication) == null
                ? null
                : authentication.trim().toLowerCase(Locale.ROOT);
    }

    /** The user name of {@code basic}. */
    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = blankToNull(username);
    }

    /** The password of {@code basic}; a secret. */
    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = blankToNull(password);
    }

    /** The fixed token of {@code bearer}; a secret. */
    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = blankToNull(token);
    }

    /** The token endpoint of {@code oauth2-client-credentials}, for example {@code https://login.microsoftonline.com/<tenant>/oauth2/v2.0/token}. */
    public String getTokenUrl() {
        return tokenUrl;
    }

    public void setTokenUrl(String tokenUrl) {
        this.tokenUrl = blankToNull(tokenUrl) == null ? null : tokenUrl.trim();
    }

    /** The client id of {@code oauth2-client-credentials}. */
    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = blankToNull(clientId);
    }

    /** The client secret of {@code oauth2-client-credentials}; a secret. */
    public String getClientSecret() {
        return clientSecret;
    }

    public void setClientSecret(String clientSecret) {
        this.clientSecret = blankToNull(clientSecret);
    }

    /** The {@code scope} of the token request (optional): space separated. */
    public String getScope() {
        return scope;
    }

    public void setScope(String scope) {
        this.scope = blankToNull(scope);
    }

    /**
     * How the client authenticates at the token endpoint: {@code client-secret-post} (default,
     * client id and secret in the form body) or {@code client-secret-basic} (HTTP basic
     * authentication, which SAP XSUAA and many other servers expect).
     */
    public String getTokenClientAuthentication() {
        return tokenClientAuthentication;
    }

    public void setTokenClientAuthentication(String tokenClientAuthentication) {
        this.tokenClientAuthentication = blankToNull(tokenClientAuthentication) == null
                ? null
                : tokenClientAuthentication.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Whether the service needs a CSRF token for changes (SAP Gateway): a {@code GET} of the service
     * root with {@code X-CSRF-Token: Fetch} before the first change, the token sent with every
     * {@code POST}, {@code PATCH}, {@code PUT} and {@code DELETE}, fetched anew once when the
     * service answers HTTP 403 with {@code x-csrf-token: Required}. Session cookies are kept. Default {@code false}.
     */
    public boolean isCsrfProtection() {
        return csrfProtection;
    }

    public void setCsrfProtection(boolean csrfProtection) {
        this.csrfProtection = csrfProtection;
    }

    /**
     * Fixed headers sent with every request, for example {@code sap-client: 100}. Not accepted:
     * the headers the connector manages ({@code Authorization}, {@code Cookie}, {@code Accept},
     * {@code Content-Type}, {@code If-Match}, {@code Prefer}, {@code OData-Version},
     * {@code X-CSRF-Token}, ...).
     */
    public Map<String, String> getHeaders() {
        return headers;
    }

    public void setHeaders(Map<String, String> headers) {
        this.headers = headers == null ? new LinkedHashMap<>() : new LinkedHashMap<>(headers);
    }

    /**
     * The page size to ask the server for with {@code Prefer: odata.maxpagesize=N} (the server may
     * use a smaller one); a call can override it with {@code pageSize}. Default: not sent, the server decides.
     */
    public Integer getMaxPageSize() {
        return maxPageSize;
    }

    public void setMaxPageSize(Integer maxPageSize) {
        this.maxPageSize = maxPageSize;
    }

    /** The most entities a {@code query} collects over all pages; also the largest {@code maxResults} a call may ask for. Default 1000, at most 100000. */
    public int getMaxResults() {
        return maxResults;
    }

    public void setMaxResults(int maxResults) {
        this.maxResults = maxResults;
    }

    /** Time allowed to connect; default 10 s. */
    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /** Time allowed per request from sending it to the last byte of the answer; default 30 s. */
    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    /**
     * One deadline for everything an operation does (a query makes one request per page, each with its retries
     * and waits, and a change may fetch a CSRF token first); the operation fails when it expires, and no retry
     * starts when it could not finish inside it. At least {@code request-timeout}; default 3 minutes, at most 4:
     * below the engine's default job lock time (5 minutes), so a job does not run twice.
     */
    public Duration getMaxCallDuration() {
        return operationTimeoutAlias != null && !maxCallDurationSet ? operationTimeoutAlias : maxCallDuration;
    }

    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
        this.maxCallDurationSet = true;
    }

    /** @deprecated the former name of {@code max-call-duration}; use {@link #getMaxCallDuration()} */
    @Deprecated
    public Duration getOperationTimeout() {
        return getMaxCallDuration();
    }

    /**
     * @deprecated the former name of {@code max-call-duration}; still honoured (a warning names the service at
     *     startup), but setting both names fails the startup.
     */
    @Deprecated
    public void setOperationTimeout(Duration operationTimeout) {
        this.operationTimeoutAlias = operationTimeout;
    }

    /**
     * How often a retryable answer is retried: HTTP 429 for every call, HTTP 502, 503 and 504 for
     * calls that can be repeated safely ({@code GET}, {@code PUT}, {@code PATCH}, {@code DELETE},
     * not {@code POST}). Default 3, {@code 0} disables retries.
     */
    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    /** The first wait of a retry without {@code Retry-After}; doubles with each retry up to {@link #getMaxRetryWait()}. Default 1 s. */
    public Duration getRetryDelay() {
        return retryDelay;
    }

    public void setRetryDelay(Duration retryDelay) {
        this.retryDelay = retryDelay;
    }

    /** The longest single wait; a longer {@code Retry-After} fails the call at once. Default 30 s. */
    public Duration getMaxRetryWait() {
        return maxRetryWait;
    }

    public void setMaxRetryWait(Duration maxRetryWait) {
        this.maxRetryWait = maxRetryWait;
    }

    /**
     * The longest text the delegate stores as a string variable; a longer result text is stored as a
     * JSON object value (needs Spin JSON). Default 2000, the column width of Operaton's Oracle schema
     * (NVARCHAR2(2000)); 1 to 4000, where 4000 is the width on the other databases.
     */
    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    /** A copy, so that later changes of this bean do not reach a validated registry. */
    ODataServiceConfig copy() {
        ODataServiceConfig copy = new ODataServiceConfig();
        copy.serviceRoot = serviceRoot;
        copy.authentication = authentication;
        copy.username = username;
        copy.password = password;
        copy.token = token;
        copy.tokenUrl = tokenUrl;
        copy.clientId = clientId;
        copy.clientSecret = clientSecret;
        copy.scope = scope;
        copy.tokenClientAuthentication = tokenClientAuthentication;
        copy.csrfProtection = csrfProtection;
        copy.headers = new LinkedHashMap<>(headers);
        copy.maxPageSize = maxPageSize;
        copy.maxResults = maxResults;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxCallDuration = maxCallDuration;
        copy.maxCallDurationSet = maxCallDurationSet;
        copy.operationTimeoutAlias = operationTimeoutAlias;
        copy.maxRetries = maxRetries;
        copy.retryDelay = retryDelay;
        copy.maxRetryWait = maxRetryWait;
        copy.stringVariableLimit = stringVariableLimit;
        return copy;
    }

    /** Checks the configuration; throws {@link ODataException} naming the service and the problem. */
    void validate(String name) {
        String where = "OData service '" + name + "': ";
        if (!Names.SERVICE_NAME.matcher(name).matches()) {
            throw new ODataException("OData service name '" + name
                    + "' must be 1 to 64 letters, digits, '_', '.' or '-', starting with a letter or digit");
        }
        checkSecureUrl(where, "service-root", serviceRoot);
        if (authentication == null) {
            throw new ODataException(where + "authentication is required: " + AUTH_NONE + ", " + AUTH_BASIC + ", "
                    + AUTH_BEARER + " or " + AUTH_OAUTH2);
        }
        switch (authentication) {
            case AUTH_NONE -> {
                forbid(where, "username, password", username != null || password != null);
                forbid(where, "token", token != null);
                forbid(where, "token-url, client-id, client-secret, scope", oauthSet());
            }
            case AUTH_BASIC -> {
                require(where, "username", username);
                require(where, "password", password);
                forbid(where, "token", token != null);
                forbid(where, "token-url, client-id, client-secret, scope", oauthSet());
                if (username.indexOf(':') >= 0) {
                    throw new ODataException(where + "username must not contain ':' (basic authentication)");
                }
            }
            case AUTH_BEARER -> {
                require(where, "token", token);
                forbid(where, "username, password", username != null || password != null);
                forbid(where, "token-url, client-id, client-secret, scope", oauthSet());
                requireHeaderSafe(where, "token", token);
            }
            case AUTH_OAUTH2 -> {
                checkSecureUrl(where, "token-url", tokenUrl);
                require(where, "client-id", clientId);
                require(where, "client-secret", clientSecret);
                forbid(where, "username, password", username != null || password != null);
                forbid(where, "token", token != null);
                if (!CLIENT_AUTH_POST.equals(tokenClientAuthentication)
                        && !CLIENT_AUTH_BASIC.equals(tokenClientAuthentication)) {
                    throw new ODataException(where + "token-client-authentication must be " + CLIENT_AUTH_POST + " or "
                            + CLIENT_AUTH_BASIC);
                }
            }
            default ->
                throw new ODataException(where + "authentication must be " + AUTH_NONE + ", " + AUTH_BASIC + ", "
                        + AUTH_BEARER + " or " + AUTH_OAUTH2 + ", was '" + authentication + "'");
        }
        headers.forEach((header, value) -> {
            if (header == null || !HEADER_NAME.matcher(header).matches()) {
                throw new ODataException(where + "headers: '" + header + "' is not a valid header name");
            }
            if (RESERVED_HEADERS.contains(header.toLowerCase(Locale.ROOT))) {
                throw new ODataException(where + "headers: " + header
                        + " is set by the connector (authentication, content negotiation, concurrency control) and"
                        + " cannot be configured");
            }
            if (value == null || value.isBlank()) {
                throw new ODataException(where + "headers: the value of " + header + " is blank");
            }
            requireHeaderSafe(where, "headers." + header, value);
        });
        if (maxPageSize != null && (maxPageSize < 1 || maxPageSize > MAX_MAX_RESULTS)) {
            throw new ODataException(
                    where + "max-page-size must be between 1 and " + MAX_MAX_RESULTS + ", was " + maxPageSize);
        }
        if (maxResults < 1 || maxResults > MAX_MAX_RESULTS) {
            throw new ODataException(
                    where + "max-results must be between 1 and " + MAX_MAX_RESULTS + ", was " + maxResults);
        }
        checkBounded(where, "connect-timeout", connectTimeout, true);
        checkBounded(where, "request-timeout", requestTimeout, true);
        if (operationTimeoutAlias != null) {
            if (maxCallDurationSet) {
                throw new ODataException(where + "both operation-timeout (the former name) and max-call-duration are"
                        + " set; remove operation-timeout");
            }
            LOG.warn(
                    "OData service '{}': operation-timeout is deprecated, it was renamed max-call-duration;"
                            + " its value is used as max-call-duration",
                    name);
        }
        Duration effective = getMaxCallDuration();
        checkBounded(where, "max-call-duration", effective, true);
        if (effective.compareTo(requestTimeout) < 0) {
            throw new ODataException(where + "max-call-duration must be at least request-timeout, was " + effective
                    + " (request-timeout " + requestTimeout + ")");
        }
        if (maxRetries < 0 || maxRetries > 10) {
            throw new ODataException(where + "max-retries must be between 0 and 10, was " + maxRetries);
        }
        checkBounded(where, "retry-delay", retryDelay, true);
        checkBounded(where, "max-retry-wait", maxRetryWait, false);
        if (stringVariableLimit < 1 || stringVariableLimit > MAX_STRING_VARIABLE_LIMIT) {
            throw new ODataException(where + "string-variable-limit must be between 1 and " + MAX_STRING_VARIABLE_LIMIT
                    + " (2000 on Oracle, 4000 on the other databases), was " + stringVariableLimit);
        }
    }

    private boolean oauthSet() {
        return tokenUrl != null || clientId != null || clientSecret != null || scope != null;
    }

    private static void require(String where, String property, String value) {
        if (value == null) {
            throw new ODataException(where + property + " is required for this authentication");
        }
    }

    private static void forbid(String where, String properties, boolean present) {
        if (present) {
            throw new ODataException(where + properties + " is not used by this authentication; remove it");
        }
    }

    private static void requireHeaderSafe(String where, String property, String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x20 || c > 0x7E) {
                throw new ODataException(
                        where + property + " contains a character that is not allowed in a header value");
            }
        }
    }

    /**
     * Credentials, tokens and data travel to this URL: an absolute {@code https} URL without user
     * info, query or fragment; {@code http} only for a loopback host (tests, local stubs).
     */
    static void checkSecureUrl(String where, String property, String value) {
        if (value == null) {
            throw new ODataException(where + property + " is required");
        }
        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            boolean https = "https".equals(uri.getScheme());
            boolean loopbackHttp = "http".equals(uri.getScheme())
                    && host != null
                    && (host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]"));
            if (host == null
                    || !(https || loopbackHttp)
                    || uri.getRawQuery() != null
                    || uri.getRawFragment() != null
                    || uri.getRawUserInfo() != null) {
                throw new IllegalArgumentException("an absolute https URL is required");
            }
        } catch (IllegalArgumentException e) {
            throw new ODataException(
                    where + property + " is not a valid absolute https URL without user info, query or fragment"
                            + " (http is accepted only for localhost, 127.0.0.1 and [::1])",
                    e);
        }
    }

    /** The value is set, positive (or not negative when {@code !positive}) and at most {@link #MAX_DURATION}. */
    private static void checkBounded(String where, String property, Duration value, boolean positive) {
        if (value == null || value.isNegative() || (positive && value.isZero())) {
            throw new ODataException(where + property + " must be " + (positive ? "a positive" : "a non-negative")
                    + " duration, was " + value);
        }
        if (value.compareTo(MAX_DURATION) > 0) {
            throw new ODataException(where + property + " must not exceed " + MAX_DURATION
                    + " (the engine's default job lock time is 5 minutes), was " + value);
        }
    }

    private static String trimSlash(String value) {
        String text = blankToNull(value);
        while (text != null && text.endsWith("/")) {
            text = text.substring(0, text.length() - 1);
        }
        return text;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        return "ODataServiceConfig[serviceRoot=" + serviceRoot + ", authentication=" + authentication
                + ", credentials hidden]";
    }
}
