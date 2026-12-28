/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Configuration of one named Azure Queue Storage connection: the storage account, how to authenticate, the message
 * encoding and the limits of a call. A plain mutable bean so it binds from Spring Boot properties, XML or code; {@link
 * QueueConnectionRegistry} validates it at startup and never mutates it afterwards. Secrets never appear in {@link
 * #toString()}, in an exception message or in a log.
 *
 * <p>Exactly one way to authenticate is configured:
 *
 * <ul>
 *   <li>{@code connectionString}: a storage account connection string (account key or SAS inside);
 *   <li>{@code accountName} and {@code accountKey} (shared key); the endpoint defaults to {@code
 *       https://<accountName>.queue.core.windows.net};
 *   <li>{@code sasToken} with {@code endpoint} or {@code accountName};
 *   <li>otherwise an Azure identity (Microsoft Entra ID) with {@code endpoint} or {@code accountName}: a client secret
 *       ({@code tenantId}, {@code clientId}, {@code clientSecret}), a managed identity ({@code managedIdentity},
 *       optionally with the {@code clientId} of a user-assigned one), or the {@code DefaultAzureCredential} chain.
 * </ul>
 */
public class QueueConnectionConfig {

    private static final Logger LOG = LoggerFactory.getLogger(QueueConnectionConfig.class);

    /** How the text of a message is stored in the queue. */
    public enum MessageEncoding {
        /** The body is stored as it is. The default. */
        TEXT,
        /** The UTF-8 bytes of the body are stored Base64 encoded, as Azure Functions queue triggers expect by default. */
        BASE64
    }

    /** The shortest call timeout. */
    public static final Duration MIN_CALL_TIMEOUT = Duration.ofSeconds(1);

    /**
     * The longest call and startup timeout: an operational ceiling, a call runs on a job executor thread and a call that
     * may block it for longer is a misconfiguration.
     */
    public static final Duration MAX_CALL_TIMEOUT = Duration.ofMinutes(10);

    /** The largest message Queue Storage accepts: 64 KiB. */
    public static final int SERVICE_MAX_MESSAGE_BYTES = 65_536;

    /** The most messages one receive or peek returns: 32, the limit of the service. */
    public static final int SERVICE_MAX_MESSAGES = 32;

    private static final Pattern ACCOUNT_NAME = Pattern.compile("[a-z0-9]{3,24}");
    private static final Pattern LOOPBACK_V4 = Pattern.compile("127(\\.\\d{1,3}){3}");

    private String connectionString;
    private String accountName;
    private String accountKey;
    private String sasToken;
    private String endpoint;
    private String tenantId;
    private String clientId;
    private String clientSecret;
    private boolean managedIdentity;
    private String authorityHost;
    private MessageEncoding messageEncoding = MessageEncoding.TEXT;
    private Duration callTimeout = Duration.ofSeconds(30);
    private Duration connectTimeout = Duration.ofSeconds(10);
    private int maxTries = 3;
    private Duration retryDelay = Duration.ofSeconds(1);
    private int maxBodyBytes = SERVICE_MAX_MESSAGE_BYTES;
    private int maxReceiveMessages = SERVICE_MAX_MESSAGES;
    private Duration startupTimeout = Duration.ofSeconds(60);
    private boolean createQueues;
    private boolean allowInsecureHttp;

    /** Storage account connection string; exclusive with every other credential and with the endpoint. Never logged. */
    public String getConnectionString() {
        return connectionString;
    }

    public void setConnectionString(String connectionString) {
        this.connectionString = blankToNull(connectionString);
    }

    /** The storage account name; with {@code accountKey}, or for the endpoint of a SAS token or an Azure identity. */
    public String getAccountName() {
        return accountName;
    }

    public void setAccountName(String accountName) {
        this.accountName = blankToNull(accountName);
    }

    /** The storage account key (shared key authentication). Never logged. */
    public String getAccountKey() {
        return accountKey;
    }

    public void setAccountKey(String accountKey) {
        this.accountKey = blankToNull(accountKey);
    }

    /** Shared access signature token, with or without the leading {@code ?}. Never logged. */
    public String getSasToken() {
        return sasToken;
    }

    public void setSasToken(String sasToken) {
        String token = blankToNull(sasToken);
        this.sasToken = token != null && token.startsWith("?") ? token.substring(1) : token;
    }

    /**
     * Queue service endpoint, for example {@code http://127.0.0.1:10001/devstoreaccount1} (Azurite); defaults to
     * {@code https://<accountName>.queue.core.windows.net}.
     */
    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = blankToNull(endpoint);
    }

    /** Microsoft Entra tenant of the client secret credential. */
    public String getTenantId() {
        return tenantId;
    }

    public void setTenantId(String tenantId) {
        this.tenantId = blankToNull(tenantId);
    }

    /** Client id of the app registration (with {@code clientSecret}) or of a user-assigned managed identity. */
    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = blankToNull(clientId);
    }

    /** Client secret of the app registration. Never logged. */
    public String getClientSecret() {
        return clientSecret;
    }

    public void setClientSecret(String clientSecret) {
        this.clientSecret = blankToNull(clientSecret);
    }

    /** Authenticate with the managed identity of the host only, not with the whole default chain. */
    public boolean isManagedIdentity() {
        return managedIdentity;
    }

    public void setManagedIdentity(boolean managedIdentity) {
        this.managedIdentity = managedIdentity;
    }

    /** Microsoft Entra ID authority for sovereign clouds, for example {@code https://login.microsoftonline.us}. */
    public String getAuthorityHost() {
        return authorityHost;
    }

    public void setAuthorityHost(String authorityHost) {
        this.authorityHost = blankToNull(authorityHost);
    }

    /** How message bodies are stored: {@code TEXT} (default) or {@code BASE64}. Applies to sending and receiving. */
    public MessageEncoding getMessageEncoding() {
        return messageEncoding;
    }

    public void setMessageEncoding(MessageEncoding messageEncoding) {
        this.messageEncoding = messageEncoding;
    }

    /**
     * The longest one call may take, every retry of the client included; the call fails after that. 1 second to 10
     * minutes, default 30 seconds.
     */
    public Duration getCallTimeout() {
        return callTimeout;
    }

    public void setCallTimeout(Duration callTimeout) {
        this.callTimeout = callTimeout;
    }

    /** The longest to wait for the TCP connection; positive and at most {@code call-timeout}, default 10 seconds. */
    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /**
     * Attempts per request including the first, 1 to 10, default 3. The client retries connection errors, timeouts and 5xx
     * answers, also when sending: a message whose answer was lost is then sent twice. Set 1 to turn the retries off.
     */
    public int getMaxTries() {
        return maxTries;
    }

    public void setMaxTries(int maxTries) {
        this.maxTries = maxTries;
    }

    /** The delay before the first retry, which grows exponentially; positive and less than {@code call-timeout}, default 1 s. */
    public Duration getRetryDelay() {
        return retryDelay;
    }

    public void setRetryDelay(Duration retryDelay) {
        this.retryDelay = retryDelay;
    }

    /**
     * The largest message in bytes the connector sends or accepts, as stored in the queue (UTF-8, after Base64 encoding),
     * 1 to {@value #SERVICE_MAX_MESSAGE_BYTES} (the limit of the service). A larger message to send fails when the step
     * runs; a larger received message is poison.
     */
    public int getMaxBodyBytes() {
        return maxBodyBytes;
    }

    public void setMaxBodyBytes(int maxBodyBytes) {
        this.maxBodyBytes = maxBodyBytes;
    }

    /** The most messages one receive or peek of a call or a poll may ask for, 1 to {@value #SERVICE_MAX_MESSAGES}. */
    public int getMaxReceiveMessages() {
        return maxReceiveMessages;
    }

    public void setMaxReceiveMessages(int maxReceiveMessages) {
        this.maxReceiveMessages = maxReceiveMessages;
    }

    /**
     * The longest checking an inbound queue at startup may take (a storage account that does not answer fails the start
     * after that). 1 second to 10 minutes, default 60 seconds.
     */
    public Duration getStartupTimeout() {
        return startupTimeout;
    }

    public void setStartupTimeout(Duration startupTimeout) {
        this.startupTimeout = startupTimeout;
    }

    /**
     * Whether a queue that does not exist is created when the connection first uses it (once per queue and connection).
     * Default {@code false}: a missing queue fails the call. Creating needs the permission to create queues.
     */
    public boolean isCreateQueues() {
        return createQueues;
    }

    public void setCreateQueues(boolean createQueues) {
        this.createQueues = createQueues;
    }

    /**
     * Allows {@code http://} endpoints that are not loopback addresses. Off by default: with it off, an account key
     * signature or a SAS token never travels in clear text to another host.
     */
    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    /** An independent copy: the registry works on a snapshot that later setter calls cannot change. */
    QueueConnectionConfig copy() {
        QueueConnectionConfig c = new QueueConnectionConfig();
        c.connectionString = connectionString;
        c.accountName = accountName;
        c.accountKey = accountKey;
        c.sasToken = sasToken;
        c.endpoint = endpoint;
        c.tenantId = tenantId;
        c.clientId = clientId;
        c.clientSecret = clientSecret;
        c.managedIdentity = managedIdentity;
        c.authorityHost = authorityHost;
        c.messageEncoding = messageEncoding;
        c.callTimeout = callTimeout;
        c.connectTimeout = connectTimeout;
        c.maxTries = maxTries;
        c.retryDelay = retryDelay;
        c.maxBodyBytes = maxBodyBytes;
        c.maxReceiveMessages = maxReceiveMessages;
        c.startupTimeout = startupTimeout;
        c.createQueues = createQueues;
        c.allowInsecureHttp = allowInsecureHttp;
        return c;
    }

    /** Checks the configuration; throws {@link AzureStorageQueueException} naming the connection and the problem. */
    void validate(String connectionName) {
        String where = "Azure Queue Storage connection '" + connectionName + "': ";
        checkUri(where, "endpoint", endpoint);
        checkUri(where, "authority-host", authorityHost);
        if (endpoint != null && URI.create(endpoint).getRawQuery() != null) {
            throw new AzureStorageQueueException(where + "endpoint must not contain a query; use sas-token");
        }
        if (accountKey != null && accountName == null) {
            throw new AzureStorageQueueException(where + "account-key requires account-name");
        }
        if (accountName != null && !ACCOUNT_NAME.matcher(accountName).matches()) {
            throw new AzureStorageQueueException(where
                    + "account-name must be the bare storage account name (3 to 24 lower-case letters and digits)");
        }
        if (connectionString != null) {
            try {
                ConnectionStrings.requireUniqueSettings(connectionString);
            } catch (IllegalArgumentException e) {
                throw new AzureStorageQueueException(
                        where + "connection-string repeats a setting; each setting may" + " occur once");
            }
        }
        checkTransport(where);
        boolean identityProperties = tenantId != null
                || clientId != null
                || clientSecret != null
                || managedIdentity
                || authorityHost != null;
        if (connectionString != null) {
            if (endpoint != null
                    || accountName != null
                    || accountKey != null
                    || sasToken != null
                    || identityProperties) {
                throw new AzureStorageQueueException(where
                        + "connection-string cannot be combined with endpoint, account-name, account-key, sas-token or"
                        + " identity settings");
            }
        } else if (accountKey != null) {
            if (sasToken != null || identityProperties) {
                throw new AzureStorageQueueException(
                        where + "account-key cannot be combined with sas-token or identity settings");
            }
        } else if (sasToken != null) {
            if (identityProperties) {
                throw new AzureStorageQueueException(where + "sas-token cannot be combined with identity settings");
            }
            requireAccount(where, "sas-token");
        } else {
            requireAccount(where, "an Azure identity");
            if (clientSecret != null && (tenantId == null || clientId == null)) {
                throw new AzureStorageQueueException(
                        where + "client-secret requires tenant-id and client-id (client secret credential)");
            }
            if (managedIdentity && (clientSecret != null || tenantId != null || authorityHost != null)) {
                throw new AzureStorageQueueException(
                        where + "managed-identity cannot be combined with client-secret, tenant-id or authority-host");
            }
        }
        if (messageEncoding == null) {
            throw new AzureStorageQueueException(where + "message-encoding must be TEXT or BASE64");
        }
        if (callTimeout == null
                || callTimeout.compareTo(MIN_CALL_TIMEOUT) < 0
                || callTimeout.compareTo(MAX_CALL_TIMEOUT) > 0) {
            throw new AzureStorageQueueException(where + "call-timeout must be between " + MIN_CALL_TIMEOUT + " and "
                    + MAX_CALL_TIMEOUT + ", was " + callTimeout);
        }
        if (connectTimeout == null
                || connectTimeout.isZero()
                || connectTimeout.isNegative()
                || connectTimeout.compareTo(callTimeout) > 0) {
            throw new AzureStorageQueueException(where + "connect-timeout must be positive and at most call-timeout ("
                    + callTimeout + "), was " + connectTimeout);
        }
        if (maxTries < 1 || maxTries > 10) {
            throw new AzureStorageQueueException(where + "max-tries must be between 1 and 10, was " + maxTries);
        }
        if (retryDelay == null
                || retryDelay.isZero()
                || retryDelay.isNegative()
                || retryDelay.compareTo(callTimeout) >= 0) {
            throw new AzureStorageQueueException(where + "retry-delay must be positive and less than call-timeout ("
                    + callTimeout + "), was " + retryDelay);
        }
        if (maxBodyBytes < 1 || maxBodyBytes > SERVICE_MAX_MESSAGE_BYTES) {
            throw new AzureStorageQueueException(where + "max-body-bytes must be between 1 and "
                    + SERVICE_MAX_MESSAGE_BYTES + " (the limit of the service), was " + maxBodyBytes);
        }
        if (maxReceiveMessages < 1 || maxReceiveMessages > SERVICE_MAX_MESSAGES) {
            throw new AzureStorageQueueException(where + "max-receive-messages must be between 1 and "
                    + SERVICE_MAX_MESSAGES + " (the limit of the service), was " + maxReceiveMessages);
        }
        if (startupTimeout == null
                || startupTimeout.compareTo(MIN_CALL_TIMEOUT) < 0
                || startupTimeout.compareTo(MAX_CALL_TIMEOUT) > 0) {
            throw new AzureStorageQueueException(where + "startup-timeout must be between " + MIN_CALL_TIMEOUT + " and "
                    + MAX_CALL_TIMEOUT + ", was " + startupTimeout);
        }
    }

    /** Plain http is only for loopback addresses (Azurite) unless {@code allow-insecure-http} is set. */
    private void checkTransport(String where) {
        refuseCleartext(where, "endpoint", endpoint);
        refuseCleartext(where, "authority-host", authorityHost);
        if (connectionString == null) {
            return;
        }
        String queueEndpoint = ConnectionStrings.setting(connectionString, "QueueEndpoint");
        if (queueEndpoint != null) {
            refuseCleartext(where, "QueueEndpoint of connection-string", queueEndpoint);
        } else if ("http".equalsIgnoreCase(ConnectionStrings.setting(connectionString, "DefaultEndpointsProtocol"))) {
            if (!allowInsecureHttp) {
                throw new AzureStorageQueueException(where
                        + "connection-string uses DefaultEndpointsProtocol=http for a non-loopback account endpoint; use"
                        + " https or set allow-insecure-http");
            }
            LOG.warn(
                    "{}connection-string uses DefaultEndpointsProtocol=http: allow-insecure-http is set, so keys and SAS"
                            + " tokens travel in clear text",
                    where);
        }
    }

    private void refuseCleartext(String where, String property, String value) {
        if (value == null) {
            return;
        }
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException e) {
            // the value is not echoed: it may sit inside a connection string
            throw new AzureStorageQueueException(where + property + " is not a valid URL");
        }
        if (!"http".equalsIgnoreCase(uri.getScheme()) || isLoopback(uri.getHost())) {
            return;
        }
        if (!allowInsecureHttp) {
            throw new AzureStorageQueueException(where + property + " uses plain http for a host that is not a loopback"
                    + " address; use https or set allow-insecure-http (credentials would travel in clear text)");
        }
        LOG.warn(
                "{}{} uses plain http to a non-loopback host: allow-insecure-http is set, so keys and SAS tokens travel"
                        + " in clear text",
                where,
                property);
    }

    private static boolean isLoopback(String host) {
        if (host == null) {
            return false;
        }
        String h = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        return h.equalsIgnoreCase("localhost")
                || h.toLowerCase(Locale.ROOT).endsWith(".localhost")
                || h.equals("::1")
                || LOOPBACK_V4.matcher(h).matches();
    }

    private void requireAccount(String where, String needs) {
        if (endpoint == null && accountName == null) {
            throw new AzureStorageQueueException(where + needs + " requires endpoint or account-name");
        }
    }

    private static void checkUri(String where, String property, String value) {
        if (value == null) {
            return;
        }
        String problem = null;
        try {
            URI uri = URI.create(value);
            String scheme = uri.getScheme();
            if (uri.getHost() == null) {
                problem = "a URL with scheme and host";
            } else if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
                problem = "an http or https URL";
            } else if (uri.getRawUserInfo() != null) {
                problem = "a URL without user information";
            } else if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
                problem = "a URL without query or fragment";
            }
        } catch (IllegalArgumentException e) {
            problem = "a valid URL with scheme and host";
        }
        if (problem != null) {
            // the property is named, the value is not echoed and the parse error not chained: the value may hold a
            // secret
            throw new AzureStorageQueueException(where + property + " must be " + problem);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        String credentials = connectionString != null
                ? "connection-string"
                : accountKey != null
                        ? "account-key"
                        : sasToken != null ? "sas-token" : clientSecret != null ? "client-secret" : "azure-identity";
        return "QueueConnectionConfig[account=" + accountName + ", credentials=" + credentials + ", encoding="
                + messageEncoding + "]";
    }
}
