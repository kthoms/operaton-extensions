/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda;

import io.github.kthoms.operaton.connector.awslambda.internal.Text;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.http.apache.ApacheHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.lambda.LambdaClient;
import software.amazon.awssdk.services.lambda.model.InvokeRequest;
import software.amazon.awssdk.services.lambda.model.InvokeResponse;
import software.amazon.awssdk.services.lambda.model.LogType;

/**
 * One configured connection to Lambda. Instances are created by {@link LambdaRegistry}.
 *
 * <p>The request payload is checked against the limit of the invocation type before anything is
 * sent. Thread-safe: the SDK client is, and this class holds no other mutable state. Failures are
 * thrown as {@link LambdaConnectorException}; a function error is returned in the result.
 */
public final class LambdaConnection implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(LambdaConnection.class);
    private static final String DEFAULT_REGION = "us-east-1";

    /** Lambda's limit of the decoded client context: https://docs.aws.amazon.com/lambda/latest/api/API_Invoke.html */
    static final int MAX_CLIENT_CONTEXT_BYTES = 3583;

    private final String name;
    private final LambdaConfig config;
    private final int stringVariableLimit;
    private final LambdaClient client;
    private final AwsCredentialsProvider credentials;

    LambdaConnection(String name, LambdaConfig config, int stringVariableLimit) {
        this.name = name;
        this.config = config;
        this.stringVariableLimit = stringVariableLimit;
        this.credentials = credentialsOf(config);
        var builder = LambdaClient.builder()
                .credentialsProvider(credentials)
                .overrideConfiguration(o -> o.retryStrategy(AwsRetryStrategy.standardRetryStrategy().toBuilder()
                                .maxAttempts(config.getMaxAttempts())
                                .build())
                        // the whole call, retries, backoff and the wait for a pooled connection included,
                        // never outlives the worst case the job lock is checked against
                        .apiCallTimeout(config.worstCaseCall()))
                .httpClientBuilder(ApacheHttpClient.builder()
                        .connectionTimeout(config.getConnectTimeout())
                        .socketTimeout(config.getSocketTimeout()));
        String regionName =
                config.getRegion() != null ? config.getRegion() : config.getEndpoint() != null ? DEFAULT_REGION : null;
        if (regionName != null) {
            builder.region(Region.of(regionName));
        }
        if (config.getEndpoint() != null) {
            builder.endpointOverride(URI.create(config.getEndpoint()));
        }
        try {
            this.client = builder.build();
        } catch (RuntimeException e) {
            closeCredentials();
            throw e;
        }
    }

    private static AwsCredentialsProvider credentialsOf(LambdaConfig config) {
        if (config.getAccessKey() != null) {
            return StaticCredentialsProvider.create(
                    config.getSessionToken() != null
                            ? AwsSessionCredentials.create(
                                    config.getAccessKey(), config.getSecretKey(), config.getSessionToken())
                            : AwsBasicCredentials.create(config.getAccessKey(), config.getSecretKey()));
        }
        if (config.getProfile() != null) {
            return ProfileCredentialsProvider.create(config.getProfile());
        }
        return DefaultCredentialsProvider.builder().build();
    }

    /** The SDK client's timeout for one whole call (all attempts); equals {@link LambdaConfig#worstCaseCall()}. */
    Duration apiCallTimeout() {
        return client.serviceClientConfiguration()
                .overrideConfiguration()
                .apiCallTimeout()
                .orElseThrow(() -> new IllegalStateException("The SDK client of connection '" + name
                        + "' has no apiCallTimeout, so a call could outlive the job lock"));
    }

    /** The name this connection is configured under. */
    public String name() {
        return name;
    }

    /**
     * A copy of the validated configuration: changing it does not change this connection, so a caller can never
     * bypass validation through it.
     */
    public LambdaConfig config() {
        return config.copy();
    }

    /** The limit on the request payload of the given invocation type, in bytes. */
    public long payloadLimit(InvocationType type) {
        return type == InvocationType.EVENT ? config.getMaxAsyncPayloadBytes() : config.getMaxSyncPayloadBytes();
    }

    /**
     * Invokes a function.
     *
     * @throws LambdaPayloadTooLargeException when the payload exceeds the limit; nothing was sent
     * @throws LambdaConnectorException for any other failure
     */
    public InvokeResult invoke(InvokeCall call) {
        if (call.functionName() == null || call.functionName().isBlank()) {
            throw new LambdaConnectorException("Lambda connection '" + name + "': a function name is required");
        }
        String where = "function '" + call.functionName() + (call.qualifier() != null ? ":" + call.qualifier() : "")
                + "' on Lambda connection '" + name + "'";
        byte[] payload = call.payload();
        checkAllowed(call.functionName(), where);
        long limit = payloadLimit(call.type());
        if (payload != null && payload.length > limit) {
            throw new LambdaPayloadTooLargeException(
                    "Not invoking " + where + ": the " + payload.length + " byte payload exceeds the " + limit
                            + " byte limit of " + article(call.type()) + " invocation",
                    payload.length,
                    limit);
        }
        if (call.logTail() && call.type() == InvocationType.EVENT) {
            throw new LambdaConnectorException(
                    "Cannot invoke " + where + ": logTail is only available for RequestResponse invocations");
        }
        if (call.clientContext() != null && call.type() == InvocationType.EVENT) {
            throw new LambdaConnectorException(
                    "Cannot invoke " + where + ": clientContext is only available for RequestResponse invocations");
        }
        byte[] clientContext =
                call.clientContext() == null ? null : call.clientContext().getBytes(StandardCharsets.UTF_8);
        if (clientContext != null && clientContext.length > MAX_CLIENT_CONTEXT_BYTES) {
            throw new LambdaConnectorException("Cannot invoke " + where + ": the clientContext is "
                    + clientContext.length + " bytes, Lambda accepts at most " + MAX_CLIENT_CONTEXT_BYTES);
        }
        InvokeRequest.Builder request = InvokeRequest.builder()
                .functionName(call.functionName())
                .invocationType(call.type().awsName());
        if (call.qualifier() != null) {
            request.qualifier(call.qualifier());
        }
        if (payload != null) {
            request.payload(SdkBytes.fromByteArrayUnsafe(payload));
        }
        if (clientContext != null) {
            request.clientContext(Base64.getEncoder().encodeToString(clientContext));
        }
        if (call.logTail()) {
            request.logType(LogType.TAIL);
        }
        try {
            InvokeResponse response = client.invoke(request.build());
            if (call.type() == InvocationType.EVENT && response.statusCode() != 202) {
                throw new LambdaConnectorException("Cannot invoke " + where + ": an Event invocation answered HTTP "
                        + response.statusCode() + " instead of 202 (accepted)");
            }
            String logTail = decodeLog(response.logResult(), where);
            byte[] body = response.payload() == null
                    ? new byte[0]
                    : response.payload().asByteArray();
            LOG.debug(
                    "Invoked {} ({}): status {}, functionError {}, {} response bytes",
                    where,
                    call.type().awsName(),
                    response.statusCode(),
                    response.functionError(),
                    body.length);
            return new InvokeResult(
                    response.statusCode(),
                    response.functionError(),
                    response.executedVersion(),
                    body,
                    logTail,
                    response.responseMetadata().requestId());
        } catch (AwsServiceException e) {
            throw new LambdaConnectorException(
                    Text.cut(
                            "Cannot invoke " + where + ": "
                                    + (e.awsErrorDetails() != null
                                            ? e.awsErrorDetails().errorCode() + ", "
                                            : "")
                                    + "HTTP " + e.statusCode() + ", " + e.getMessage(),
                            stringVariableLimit),
                    e);
        } catch (SdkException e) {
            throw new LambdaConnectorException(
                    Text.cut("Cannot invoke " + where + ": " + e.getMessage(), stringVariableLimit), e);
        }
    }

    private static String article(InvocationType type) {
        return type == InvocationType.EVENT ? "an Event" : "a RequestResponse";
    }

    /** The log tail's last {@code stringVariableLimit} characters: the end of a log is what matters. */
    private String decodeLog(String encoded, String where) {
        if (encoded == null) {
            return null;
        }
        try {
            return Text.cutKeepingEnd(
                    new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8), stringVariableLimit);
        } catch (IllegalArgumentException e) {
            throw new LambdaConnectorException(
                    "Cannot invoke " + where + ": the X-Amz-Log-Result header is not valid Base64", e);
        }
    }

    /** Refuses a function outside {@code allowed-functions}; nothing is sent. */
    private void checkAllowed(String functionName, String where) {
        if (config.getAllowedFunctions().isEmpty()) {
            return;
        }
        String requested = stripQualifier(functionName.trim());
        for (String allowed : config.getAllowedFunctions()) {
            if (stripQualifier(allowed.trim()).equals(requested)) {
                return;
            }
        }
        throw new LambdaConnectorException(
                "Not invoking " + where + ": the function is not in allowed-functions of the connection");
    }

    /**
     * The function reference without a trailing qualifier: {@code name[:q]}, {@code
     * account:function:name[:q]} or {@code arn:partition:lambda:region:account:function:name[:q]}.
     */
    static String stripQualifier(String reference) {
        String[] parts = reference.split(":", -1);
        int keep = reference.startsWith("arn:") ? 7 : parts.length > 1 && "function".equals(parts[1]) ? 3 : 1;
        if (parts.length <= keep) {
            return reference;
        }
        return String.join(":", java.util.Arrays.copyOf(parts, keep));
    }

    @Override
    public void close() {
        try {
            client.close();
        } finally {
            closeCredentials();
        }
    }

    /** The SDK does not close a provider it was given, so the connection does. */
    private void closeCredentials() {
        if (credentials instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception e) {
                LOG.warn("Closing the credentials provider of Lambda connection '{}' failed: {}", name, e.toString());
            }
        }
    }
}
