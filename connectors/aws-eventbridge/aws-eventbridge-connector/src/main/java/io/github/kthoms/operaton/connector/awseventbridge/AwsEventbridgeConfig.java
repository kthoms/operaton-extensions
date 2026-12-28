/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import io.github.kthoms.operaton.connector.awseventbridge.internal.RedactedCause;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;

/**
 * The settings of the connector: the AWS connection (region, optional endpoint override, credentials), the limits on
 * what a call may carry, the deadlines of the calls, the entry retries and the sender threads of after-commit
 * deliveries. A plain mutable bean so it binds from properties or code; {@link AwsEventbridgeRegistry} validates a copy
 * at startup and never mutates it afterwards. The credentials never appear in {@link #toString()} or in a message.
 *
 * <p>Credentials: when neither {@code accessKey} nor {@code profile} nor a {@code credentialsProvider} is set, the AWS
 * default provider chain is used (environment, system properties, shared profile, container and instance credentials,
 * web identity). Credentials are never accepted per call.
 */
public class AwsEventbridgeConfig {

    /** The most entries one PutEvents call takes, a limit of the service. */
    public static final int SERVICE_MAX_ENTRIES = 10;

    /** The most bytes of one PutEvents request, a limit of the service (256 KB). */
    public static final int SERVICE_MAX_REQUEST_BYTES = 262_144;

    /** Default {@code string-variable-limit}: 2000 characters, the width of the engine's text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;

    private static final Logger LOG = LoggerFactory.getLogger(AwsEventbridgeConfig.class);
    private static final Pattern EVENT_BUS = Pattern.compile("[\\.\\-_/A-Za-z0-9]{1,256}|arn:[A-Za-z0-9:/_.-]{1,1000}");

    private String endpoint;
    private String region;
    private String accessKey;
    private String secretKey;
    private String sessionToken;
    private String profile;
    private AwsCredentialsProvider credentialsProvider;
    private boolean allowInsecureHttp;
    private Duration connectTimeout = Duration.ofSeconds(5);
    private Duration requestTimeout = Duration.ofSeconds(10);
    private Duration apiCallTimeout = Duration.ofSeconds(30);
    private Duration maxCallDuration = Duration.ofSeconds(60);
    private int maxConnections = 50;
    private String defaultEventBus;
    private int maxEntries = SERVICE_MAX_ENTRIES;
    private int maxRequestBytes = SERVICE_MAX_REQUEST_BYTES;
    private int maxResources = 10;
    private int maxDetailDepth = 64;
    private int maxScheduleInputBytes = 8192;
    private int maxResponseBytes = 1_048_576;
    private int maxEntryAttempts = 3;
    private Duration entryRetryBackoff = Duration.ofMillis(200);
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;
    private String deliveryFailureMode = "LOG";
    private int afterCommitThreads = 1;
    private int afterCommitQueueCapacity = 1000;
    private Duration afterCommitShutdownTimeout = Duration.ofSeconds(10);
    private List<String> allowedTargetArnPatterns = List.of();
    private List<String> allowedRoleArns = List.of();
    private List<String> allowedEventBuses = List.of();

    /** Endpoint override for EventBridge and Scheduler (LocalStack, a VPC endpoint); unset for AWS. */
    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = blankToNull(endpoint);
    }

    /** AWS region; defaults to {@code us-east-1} with an endpoint override, else the AWS default region chain. */
    public String getRegion() {
        return region;
    }

    public void setRegion(String region) {
        this.region = blankToNull(region);
    }

    public String getAccessKey() {
        return accessKey;
    }

    public void setAccessKey(String accessKey) {
        this.accessKey = blankToNull(accessKey);
    }

    public String getSecretKey() {
        return secretKey;
    }

    public void setSecretKey(String secretKey) {
        this.secretKey = blankToNull(secretKey);
    }

    public String getSessionToken() {
        return sessionToken;
    }

    public void setSessionToken(String sessionToken) {
        this.sessionToken = blankToNull(sessionToken);
    }

    /** Named profile of the shared AWS credentials/config files. */
    public String getProfile() {
        return profile;
    }

    public void setProfile(String profile) {
        this.profile = blankToNull(profile);
    }

    /**
     * A credentials provider of the application (a secret store, a custom STS call); excludes {@code accessKey} and
     * {@code profile}. Not expressible in {@code bpm-platform.xml}: a shared engine sets it in a plugin subclass.
     */
    public AwsCredentialsProvider getCredentialsProvider() {
        return credentialsProvider;
    }

    public void setCredentialsProvider(AwsCredentialsProvider credentialsProvider) {
        this.credentialsProvider = credentialsProvider;
    }

    /**
     * Allows {@code http://} endpoints that are not loopback addresses (SEC-3). Off by default: with it off, the
     * credentials and signed requests never travel in clear text to another host, and only {@code http} and
     * {@code https} endpoints are accepted. Setting it logs a warning at startup.
     */
    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    /** Time to open a connection; default 5 seconds. */
    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /** Deadline of one HTTP attempt, the answer included; default 10 seconds. */
    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    /** Deadline of one API call with all SDK attempts of it; at least {@code requestTimeout}; default 30 seconds. */
    public Duration getApiCallTimeout() {
        return apiCallTimeout;
    }

    public void setApiCallTimeout(Duration apiCallTimeout) {
        this.apiCallTimeout = apiCallTimeout;
    }

    /**
     * Deadline of a whole connector call, the retries of failed entries and the waits between them included; at least
     * {@code apiCallTimeout}; default 60 seconds.
     */
    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
    }

    /** Size of the HTTP connection pool; default 50. */
    public int getMaxConnections() {
        return maxConnections;
    }

    public void setMaxConnections(int maxConnections) {
        this.maxConnections = maxConnections;
    }

    /** The event bus (name or ARN) used when a call names none; unset: the account's default bus. */
    public String getDefaultEventBus() {
        return defaultEventBus;
    }

    public void setDefaultEventBus(String defaultEventBus) {
        this.defaultEventBus = blankToNull(defaultEventBus);
    }

    /** The most entries one call may carry, 1 to 10 (the service limit); default 10. */
    public int getMaxEntries() {
        return maxEntries;
    }

    public void setMaxEntries(int maxEntries) {
        this.maxEntries = maxEntries;
    }

    /**
     * The most bytes the entries of one call may total, counted as the service counts them (UTF-8 of source, detail
     * type, detail and resources, plus 14 for a time); 1 to 262144 (the service limit); default 262144.
     */
    public int getMaxRequestBytes() {
        return maxRequestBytes;
    }

    public void setMaxRequestBytes(int maxRequestBytes) {
        this.maxRequestBytes = maxRequestBytes;
    }

    /** The most resource ARNs one event may list, 0 to 100; default 10. */
    public int getMaxResources() {
        return maxResources;
    }

    public void setMaxResources(int maxResources) {
        this.maxResources = maxResources;
    }

    /** The deepest nesting of an event detail or a schedule input, 1 to 1000; default 64. */
    public int getMaxDetailDepth() {
        return maxDetailDepth;
    }

    public void setMaxDetailDepth(int maxDetailDepth) {
        this.maxDetailDepth = maxDetailDepth;
    }

    /** The most UTF-8 bytes of the input of a schedule, 1 to 262144; default 8192. */
    public int getMaxScheduleInputBytes() {
        return maxScheduleInputBytes;
    }

    public void setMaxScheduleInputBytes(int maxScheduleInputBytes) {
        this.maxScheduleInputBytes = maxScheduleInputBytes;
    }

    /** The most bytes of one answer of AWS that are read, 1 to 16777216 (16 MiB); default 1048576 (1 MiB). */
    public int getMaxResponseBytes() {
        return maxResponseBytes;
    }

    public void setMaxResponseBytes(int maxResponseBytes) {
        this.maxResponseBytes = maxResponseBytes;
    }

    /**
     * How often an entry that EventBridge reports as failed with a retryable error is sent, the first send included,
     * 1 to 10; default 3.
     */
    public int getMaxEntryAttempts() {
        return maxEntryAttempts;
    }

    public void setMaxEntryAttempts(int maxEntryAttempts) {
        this.maxEntryAttempts = maxEntryAttempts;
    }

    /** The wait before the first retry of failed entries, doubled for each further one; default 200 ms. */
    public Duration getEntryRetryBackoff() {
        return entryRetryBackoff;
    }

    public void setEntryRetryBackoff(Duration entryRetryBackoff) {
        this.entryRetryBackoff = entryRetryBackoff;
    }

    /**
     * The longest text a delegate stores as a string variable, 1 to 4000; longer text becomes a JSON object value
     * (needs Spin JSON); default 2000, the width of the text column on Oracle.
     */
    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    /**
     * What happens when an after-commit delivery fails: {@code LOG} (default): the failure is logged at ERROR and passed
     * to the {@link io.github.kthoms.operaton.connector.awseventbridge.outbound.DeliveryFailureHandler}, the process has
     * moved on and the event is lost; {@code THROW}: additionally a delivery that cannot be queued (queue full, sender
     * closed) is thrown to the caller of the committed command. Neither retries or fails the process for a send that
     * failed on a sender thread: use {@code deliveryMode: IMMEDIATE} for events that must not be lost.
     */
    public String getDeliveryFailureMode() {
        return deliveryFailureMode;
    }

    public void setDeliveryFailureMode(String deliveryFailureMode) {
        this.deliveryFailureMode = deliveryFailureMode == null ? null : deliveryFailureMode.trim();
    }

    /** The number of sender threads of after-commit deliveries, 1 to 256; default 1. */
    public int getAfterCommitThreads() {
        return afterCommitThreads;
    }

    public void setAfterCommitThreads(int afterCommitThreads) {
        this.afterCommitThreads = afterCommitThreads;
    }

    /** How many after-commit deliveries may wait for a free thread, 1 to 1,000,000; default 1000. */
    public int getAfterCommitQueueCapacity() {
        return afterCommitQueueCapacity;
    }

    public void setAfterCommitQueueCapacity(int afterCommitQueueCapacity) {
        this.afterCommitQueueCapacity = afterCommitQueueCapacity;
    }

    /** How long closing waits for queued and running after-commit deliveries; positive, at most 5 minutes; default 10 s. */
    public Duration getAfterCommitShutdownTimeout() {
        return afterCommitShutdownTimeout;
    }

    public void setAfterCommitShutdownTimeout(Duration afterCommitShutdownTimeout) {
        this.afterCommitShutdownTimeout = afterCommitShutdownTimeout;
    }

    /**
     * ARN patterns a schedule's {@code targetArn} must match; empty (default): any ARN. {@code *} matches any run of
     * characters, everything else is literal (for example {@code arn:aws:sqs:eu-central-1:123456789012:delivery-*}).
     * A call whose target matches none is refused before anything is sent, without echoing the value.
     */
    public List<String> getAllowedTargetArnPatterns() {
        return allowedTargetArnPatterns;
    }

    public void setAllowedTargetArnPatterns(List<String> allowedTargetArnPatterns) {
        this.allowedTargetArnPatterns = trimmed(allowedTargetArnPatterns);
    }

    /**
     * The exact role ARNs a schedule's {@code roleArn} may name; empty (default): any ARN. Together with an IAM policy
     * that limits {@code iam:PassRole} this stops a process from handing the engine's AWS principal a role it should
     * not pass.
     */
    public List<String> getAllowedRoleArns() {
        return allowedRoleArns;
    }

    public void setAllowedRoleArns(List<String> allowedRoleArns) {
        this.allowedRoleArns = trimmed(allowedRoleArns);
    }

    /**
     * The exact event bus names or ARNs a call's {@code eventBus} may name; empty (default): any valid bus. The
     * {@code default-event-bus} is not checked against it (it is configuration, not call input).
     */
    public List<String> getAllowedEventBuses() {
        return allowedEventBuses;
    }

    public void setAllowedEventBuses(List<String> allowedEventBuses) {
        this.allowedEventBuses = trimmed(allowedEventBuses);
    }

    /** Whether a schedule may target this ARN: no pattern is configured, or one matches. */
    public boolean isTargetArnAllowed(String arn) {
        if (allowedTargetArnPatterns.isEmpty()) {
            return true;
        }
        for (String pattern : allowedTargetArnPatterns) {
            if (globMatches(pattern, arn)) {
                return true;
            }
        }
        return false;
    }

    /** Whether a schedule may use this role: no list is configured, or it is on it. */
    public boolean isRoleArnAllowed(String arn) {
        return allowedRoleArns.isEmpty() || allowedRoleArns.contains(arn);
    }

    /** Whether a call may name this event bus: no list is configured, or it is on it. */
    public boolean isEventBusAllowed(String bus) {
        return allowedEventBuses.isEmpty() || allowedEventBuses.contains(bus);
    }

    /** Whether the text is an event bus name or ARN of the shape the service accepts. */
    public static boolean isEventBusName(String value) {
        return value != null && EVENT_BUS.matcher(value).matches();
    }

    private static List<String> trimmed(List<String> values) {
        if (values == null) {
            return List.of();
        }
        List<String> copy = new java.util.ArrayList<>(values.size());
        for (String value : values) {
            copy.add(value == null ? "" : value.trim());
        }
        return List.copyOf(copy);
    }

    /** {@code *} matches any run of characters (also none), every other character is literal. */
    static boolean globMatches(String pattern, String value) {
        int p = 0;
        int v = 0;
        int star = -1;
        int mark = 0;
        while (v < value.length()) {
            if (p < pattern.length() && pattern.charAt(p) == '*') {
                star = p++;
                mark = v;
            } else if (p < pattern.length() && pattern.charAt(p) == value.charAt(v)) {
                p++;
                v++;
            } else if (star >= 0) {
                p = star + 1;
                v = ++mark;
            } else {
                return false;
            }
        }
        while (p < pattern.length() && pattern.charAt(p) == '*') {
            p++;
        }
        return p == pattern.length();
    }

    private static void checkList(
            String property, List<String> values, java.util.function.Predicate<String> valid, String shape) {
        for (String value : values) {
            if (value.isEmpty() || value.length() > 2048 || !valid.test(value)) {
                throw new AwsEventbridgeException(property + " must hold only " + shape);
            }
        }
    }

    private static boolean plainArnText(String value, boolean wildcard) {
        return value.startsWith("arn:")
                && (wildcard || value.indexOf('*') < 0)
                && value.chars().noneMatch(c -> Character.isISOControl(c) || Character.isWhitespace(c));
    }

    /** Checks the configuration; throws {@link AwsEventbridgeException} naming the setting, never its value. */
    void validate() {
        if (endpoint != null) {
            checkEndpoint();
        }
        if ((accessKey == null) != (secretKey == null)) {
            throw new AwsEventbridgeException("access-key and secret-key must be set together");
        }
        if (sessionToken != null && accessKey == null) {
            throw new AwsEventbridgeException("session-token requires access-key and secret-key");
        }
        int sources = (accessKey != null ? 1 : 0) + (profile != null ? 1 : 0) + (credentialsProvider != null ? 1 : 0);
        if (sources > 1) {
            throw new AwsEventbridgeException(
                    "access-key, profile and credentials-provider are mutually exclusive: set at most one");
        }
        checkPositive("connect-timeout", connectTimeout);
        checkPositive("request-timeout", requestTimeout);
        checkPositive("api-call-timeout", apiCallTimeout);
        checkPositive("max-call-duration", maxCallDuration);
        checkPositive("entry-retry-backoff", entryRetryBackoff);
        if (apiCallTimeout.compareTo(requestTimeout) < 0) {
            throw new AwsEventbridgeException("api-call-timeout must be at least request-timeout");
        }
        if (maxCallDuration.compareTo(apiCallTimeout) < 0) {
            throw new AwsEventbridgeException("max-call-duration must be at least api-call-timeout");
        }
        checkRange("max-connections", maxConnections, 1, 10_000);
        checkRange("max-entries", maxEntries, 1, SERVICE_MAX_ENTRIES);
        checkRange("max-request-bytes", maxRequestBytes, 1, SERVICE_MAX_REQUEST_BYTES);
        checkRange("max-resources", maxResources, 0, 100);
        checkRange("max-detail-depth", maxDetailDepth, 1, 1000);
        checkRange("max-schedule-input-bytes", maxScheduleInputBytes, 1, SERVICE_MAX_REQUEST_BYTES);
        checkRange("max-response-bytes", maxResponseBytes, 1, 16_777_216);
        checkRange("max-entry-attempts", maxEntryAttempts, 1, 10);
        checkRange("after-commit-threads", afterCommitThreads, 1, 256);
        checkRange("after-commit-queue-capacity", afterCommitQueueCapacity, 1, 1_000_000);
        if (entryRetryBackoff.compareTo(Duration.ofSeconds(30)) > 0) {
            throw new AwsEventbridgeException("entry-retry-backoff must be at most 30 seconds");
        }
        if (afterCommitShutdownTimeout == null
                || afterCommitShutdownTimeout.isZero()
                || afterCommitShutdownTimeout.isNegative()
                || afterCommitShutdownTimeout.compareTo(Duration.ofMinutes(5)) > 0) {
            throw new AwsEventbridgeException("after-commit-shutdown-timeout must be positive and at most 5 minutes");
        }
        if (stringVariableLimit < 1 || stringVariableLimit > 4000) {
            throw new AwsEventbridgeException("string-variable-limit must be between 1 and 4000"
                    + " (the engine's text column holds 2000 characters on Oracle and 4000 elsewhere)");
        }
        if (defaultEventBus != null && !isEventBusName(defaultEventBus)) {
            throw new AwsEventbridgeException("default-event-bus must be an event bus name or ARN");
        }
        checkList(
                "allowed-target-arn-patterns",
                allowedTargetArnPatterns,
                v -> plainArnText(v, true),
                "ARN patterns starting with 'arn:' ('*' is the wildcard)");
        checkList(
                "allowed-role-arns",
                allowedRoleArns,
                v -> plainArnText(v, false),
                "exact ARNs starting with 'arn:' (no wildcard)");
        checkList(
                "allowed-event-buses",
                allowedEventBuses,
                AwsEventbridgeConfig::isEventBusName,
                "event bus names or ARNs");
        failureMode();
    }

    /** The parsed {@code deliveryFailureMode}. */
    io.github.kthoms.operaton.connector.awseventbridge.outbound.DeliveryFailureMode failureMode() {
        String text = deliveryFailureMode == null ? "" : deliveryFailureMode.toUpperCase(Locale.ROOT);
        try {
            return io.github.kthoms.operaton.connector.awseventbridge.outbound.DeliveryFailureMode.valueOf(text);
        } catch (IllegalArgumentException e) {
            throw new AwsEventbridgeException("delivery-failure-mode must be LOG or THROW", RedactedCause.of(e));
        }
    }

    private static void checkPositive(String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new AwsEventbridgeException(property + " must be a positive duration");
        }
    }

    private static void checkRange(String property, int value, int min, int max) {
        if (value < min || value > max) {
            throw new AwsEventbridgeException(property + " must be between " + min + " and " + max + ", was " + value);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /** Whether the endpoint's userinfo, if any, would carry credentials: it never may. */
    private void checkEndpoint() {
        URI uri;
        try {
            uri = URI.create(endpoint);
        } catch (IllegalArgumentException e) {
            throw new AwsEventbridgeException("endpoint is not a valid URL", RedactedCause.of(e));
        }
        if (uri.getScheme() == null || uri.getHost() == null) {
            throw new AwsEventbridgeException("endpoint is not a valid URL: scheme and host are required");
        }
        if (uri.getUserInfo() != null) {
            throw new AwsEventbridgeException("endpoint must not contain credentials (user info)");
        }
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new AwsEventbridgeException("endpoint must use http or https");
        }
        if (scheme.equals("https") || isLoopback(uri.getHost())) {
            return;
        }
        if (!allowInsecureHttp) {
            throw new AwsEventbridgeException("endpoint (host " + uri.getHost() + ") uses plain http for a host that is"
                    + " not a loopback address; use https or set allow-insecure-http (credentials and signed requests"
                    + " would travel in clear text)");
        }
        LOG.warn(
                "The EventBridge endpoint uses plain http to a non-loopback host ({}): allow-insecure-http is set, so"
                        + " credentials and signed requests travel in clear text",
                uri.getHost());
    }

    private static boolean isLoopback(String host) {
        String h = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        return h.equalsIgnoreCase("localhost")
                || h.equals("::1")
                || h.equals("0:0:0:0:0:0:0:1")
                || h.matches("127(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}");
    }

    @Override
    public String toString() {
        return "AwsEventbridgeConfig[region=" + region + ", profile=" + profile + ", defaultEventBus=" + defaultEventBus
                + ", credentials="
                + (accessKey != null ? "static" : credentialsProvider != null ? "provider" : "provider-chain") + "]";
    }

    /** A copy of every setting, so a later change of a bound bean can never bypass {@link #validate()}. */
    AwsEventbridgeConfig copy() {
        AwsEventbridgeConfig copy = new AwsEventbridgeConfig();
        copy.endpoint = endpoint;
        copy.region = region;
        copy.accessKey = accessKey;
        copy.secretKey = secretKey;
        copy.sessionToken = sessionToken;
        copy.profile = profile;
        copy.credentialsProvider = credentialsProvider;
        copy.allowInsecureHttp = allowInsecureHttp;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.apiCallTimeout = apiCallTimeout;
        copy.maxCallDuration = maxCallDuration;
        copy.maxConnections = maxConnections;
        copy.defaultEventBus = defaultEventBus;
        copy.maxEntries = maxEntries;
        copy.maxRequestBytes = maxRequestBytes;
        copy.maxResources = maxResources;
        copy.maxDetailDepth = maxDetailDepth;
        copy.maxScheduleInputBytes = maxScheduleInputBytes;
        copy.maxResponseBytes = maxResponseBytes;
        copy.maxEntryAttempts = maxEntryAttempts;
        copy.entryRetryBackoff = entryRetryBackoff;
        copy.stringVariableLimit = stringVariableLimit;
        copy.deliveryFailureMode = deliveryFailureMode;
        copy.afterCommitThreads = afterCommitThreads;
        copy.afterCommitQueueCapacity = afterCommitQueueCapacity;
        copy.afterCommitShutdownTimeout = afterCommitShutdownTimeout;
        copy.allowedTargetArnPatterns = allowedTargetArnPatterns;
        copy.allowedRoleArns = allowedRoleArns;
        copy.allowedEventBuses = allowedEventBuses;
        return copy;
    }
}
