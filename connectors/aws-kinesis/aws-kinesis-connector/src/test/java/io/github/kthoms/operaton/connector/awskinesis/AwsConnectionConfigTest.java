/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** Configuration validation: every bound has a value that passes and one that fails. */
class AwsConnectionConfigTest {

    private static AwsConnectionConfig valid() {
        AwsConnectionConfig config = new AwsConnectionConfig();
        config.setRegion("eu-west-1");
        return config;
    }

    private static void rejects(Consumer<AwsConnectionConfig> change, String fragment) {
        AwsConnectionConfig config = valid();
        change.accept(config);
        assertThatThrownBy(() -> config.validate("aws"))
                .isInstanceOf(AwsKinesisException.class)
                .hasMessageContaining(fragment);
    }

    @Test
    void theDefaultsAreValid() {
        valid().validate("aws");
    }

    @Test
    void recordSizeCapPassesAtTheLimitAndFailsOneAbove() {
        AwsConnectionConfig config = valid();
        config.setMaxRecordBytes(AwsConnectionConfig.MAX_RECORD_BYTES_LIMIT);
        config.setMaxBatchBytes(AwsConnectionConfig.MAX_RECORD_BYTES_LIMIT);
        config.validate("aws");
        rejects(c -> c.setMaxRecordBytes(AwsConnectionConfig.MAX_RECORD_BYTES_LIMIT + 1), "max-record-bytes");
        rejects(c -> c.setMaxRecordBytes(0), "max-record-bytes");
    }

    @Test
    void batchRecordCapPassesAtFiveHundredAndFailsAtFiveHundredOne() {
        AwsConnectionConfig config = valid();
        config.setMaxBatchRecords(500);
        config.validate("aws");
        rejects(c -> c.setMaxBatchRecords(501), "max-batch-records");
        rejects(c -> c.setMaxBatchRecords(0), "max-batch-records");
    }

    @Test
    void batchBytesMustCoverOneRecord() {
        rejects(
                c -> {
                    c.setMaxRecordBytes(2000);
                    c.setMaxBatchBytes(1999);
                },
                "max-batch-bytes");
        rejects(c -> c.setMaxBatchBytes(AwsConnectionConfig.MAX_RECORD_BYTES_LIMIT + 1), "max-batch-bytes");
    }

    @Test
    void timeoutsAreBounded() {
        rejects(c -> c.setConnectTimeout(Duration.ZERO), "connect-timeout");
        rejects(c -> c.setSocketTimeout(Duration.ofMinutes(11)), "socket-timeout");
        rejects(
                c -> {
                    c.setApiCallAttemptTimeout(Duration.ofSeconds(30));
                    c.setApiCallTimeout(Duration.ofSeconds(29));
                },
                "api-call-timeout");
        AwsConnectionConfig config = valid();
        config.setSocketTimeout(AwsConnectionConfig.MAX_TIMEOUT);
        config.validate("aws");
    }

    @Test
    void maxCallDurationCoversOneApiCallAndIsBounded() {
        rejects(c -> c.setMaxCallDuration(null), "max-call-duration");
        rejects(c -> c.setMaxCallDuration(Duration.ofMinutes(11)), "max-call-duration");
        rejects(
                c -> c.setMaxCallDuration(c.getApiCallTimeout().minusMillis(1)),
                "max-call-duration (PT59.999S) must be at least api-call-timeout");
        AwsConnectionConfig config = valid();
        // the default leaves room for the default attempts at the full api-call-timeout plus the waits between them
        assertThat(config.getMaxCallDuration())
                .isGreaterThan(config.getApiCallTimeout()
                        .multipliedBy(config.getPutRecordsMaxAttempts())
                        .plusMillis(300));
        config.setMaxCallDuration(config.getApiCallTimeout());
        config.validate("aws");
        config.setMaxCallDuration(AwsConnectionConfig.MAX_TIMEOUT);
        config.validate("aws");
        // the start fails: the registry validates every connection
        AwsConnectionConfig tooShort = valid();
        tooShort.setMaxCallDuration(Duration.ofSeconds(1));
        assertThatThrownBy(() -> new AwsConnectionRegistry(
                        Map.of("a", tooShort),
                        null,
                        io.github.kthoms.operaton.connector.awskinesis.outbound.DeliveryFailureMode.LOG.handler()))
                .isInstanceOf(AwsKinesisException.class)
                .hasMessageContaining("AWS connection 'a': max-call-duration");
    }

    @Test
    void credentialsComeInPairsAndExcludeAProfile() {
        rejects(c -> c.setAccessKey("a"), "together");
        rejects(c -> c.setSessionToken("t"), "session-token");
        rejects(
                c -> {
                    c.setAccessKey("a");
                    c.setSecretKey("s");
                    c.setProfile("p");
                },
                "mutually exclusive");
    }

    @Test
    void anEndpointWithUserInfoIsRefusedWithoutShowingIt() {
        AwsConnectionConfig config = valid();
        config.setEndpoint("https://user:pass-secret@kinesis.example.com");
        assertThatThrownBy(() -> config.validate("aws"))
                .isInstanceOf(AwsKinesisException.class)
                .satisfies(e ->
                        assertThat(e.getMessage()).doesNotContain("pass-secret").doesNotContain("user:"));
    }

    @Test
    void aBadDynamoDbEndpointIsNamedAsThePropertyIsSpelled() {
        rejects(c -> c.setDynamoDbEndpoint("not a url"), "dynamo-db-endpoint is not a valid URL");
        rejects(c -> c.setDynamoDbEndpoint("http://dynamo.example.com"), "dynamo-db-endpoint");
    }

    @Test
    void plainHttpToARemoteHostNeedsAnExplicitOptIn() {
        AwsConnectionConfig config = valid();
        config.setEndpoint("http://kinesis.example.com");
        assertThatThrownBy(() -> config.validate("aws"))
                .isInstanceOf(AwsKinesisException.class)
                .hasMessageContaining("allow-insecure-http");
        config.setAllowInsecureHttp(true);
        config.validate("aws");
        AwsConnectionConfig loopback = valid();
        loopback.setEndpoint("http://127.0.0.1:4566");
        loopback.validate("aws");
    }

    @Test
    void theCheckpointTableNameIsChecked() {
        rejects(c -> c.setCheckpointTable("a"), "checkpoint-table");
        rejects(c -> c.setCheckpointTable("bad name; drop"), "checkpoint-table");
    }

    @Test
    void toStringDoesNotShowSecrets() {
        AwsConnectionConfig config = valid();
        config.setAccessKey("AKIA-ACCESS-9876");
        config.setSecretKey("secret-key-5432");
        config.setSessionToken("token-1357");
        assertThat(config.toString())
                .doesNotContain("AKIA-ACCESS-9876")
                .doesNotContain("secret-key-5432")
                .doesNotContain("token-1357");
    }

    @Test
    void aRegistryRefusesNoConnectionAndAnUnknownDefault() {
        assertThatThrownBy(() -> new AwsConnectionRegistry(
                        Map.of(),
                        null,
                        io.github.kthoms.operaton.connector.awskinesis.outbound.DeliveryFailureMode.LOG.handler()))
                .isInstanceOf(AwsKinesisException.class);
        assertThatThrownBy(() -> new AwsConnectionRegistry(
                        Map.of("a", valid()),
                        "b",
                        io.github.kthoms.operaton.connector.awskinesis.outbound.DeliveryFailureMode.LOG.handler()))
                .isInstanceOf(AwsKinesisException.class);
    }
}
