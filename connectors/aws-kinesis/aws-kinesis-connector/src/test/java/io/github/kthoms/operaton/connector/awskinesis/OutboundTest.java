/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import software.amazon.awssdk.services.kinesis.model.Record;

/** The outbound side against an embedded engine and a real Kinesis (LocalStack). */
class OutboundTest {

    static final AwsKinesisConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static Object historic(ProcessInstance instance, String variable) {
        var found = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(variable)
                .singleResult();
        return found == null ? null : found.getValue();
    }

    private static String chain(Throwable throwable) {
        StringBuilder all = new StringBuilder();
        for (Throwable t = throwable; t != null; t = t.getCause()) {
            all.append(t.getClass().getName())
                    .append(": ")
                    .append(t.getMessage())
                    .append('\n');
        }
        return all.toString();
    }

    @Test
    @Deployment(resources = "bpmn/put-record.bpmn")
    void connectorPutsAfterCommitWithThePartitionKey() {
        String stream = LocalStackSupport.createStream("put", 1);

        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "put-record",
                        Variables.putValue("stream", stream)
                                .putValue("payload", Map.of("orderId", "o-1"))
                                .putValue("partition", "customer-7"));

        List<Record> records = LocalStackSupport.awaitRecords(stream, 1);
        assertThat(records).hasSize(1);
        assertThat(records.get(0).data().asUtf8String()).isEqualTo("{\"orderId\":\"o-1\"}");
        assertThat(records.get(0).partitionKey()).isEqualTo("customer-7");
    }

    @Test
    @Deployment(resources = "bpmn/put-record.bpmn")
    void explicitHashKeyChoosesTheShard() {
        String stream = LocalStackSupport.createStream("hash", 2);
        var shards = LocalStackSupport.kinesis()
                .listShards(b -> b.streamName(stream))
                .shards();
        var upper = shards.get(1);
        String hash = upper.hashKeyRange().startingHashKey();

        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "put-record",
                        Variables.putValue("stream", stream)
                                .putValue("payload", "x")
                                .putValue("partition", "any")
                                .putValue("hashKey", hash));

        List<Record> records = LocalStackSupport.awaitRecords(stream, 1);
        assertThat(records).hasSize(1);
        // the record is in the upper shard whatever its partition key hashes to
        var inUpper = LocalStackSupport.kinesis()
                .getRecords(b -> b.shardIterator(LocalStackSupport.kinesis()
                        .getShardIterator(s ->
                                s.streamName(stream).shardId(upper.shardId()).shardIteratorType("TRIM_HORIZON"))
                        .shardIterator()))
                .records();
        assertThat(inUpper).hasSize(1);
    }

    @Test
    @Deployment(resources = "bpmn/put-record-then-fail.bpmn")
    void nothingIsPutWhenTheTransactionRollsBack() {
        String stream = LocalStackSupport.createStream("rollback", 1);

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "put-record-then-fail",
                                Variables.putValue("stream", stream)
                                        .putValue("payload", "never")
                                        .putValue("partition", "k")))
                .hasMessageContaining("boom");

        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
        // nothing may arrive later either: the stream stays empty for two seconds
        org.awaitility.Awaitility.await()
                .during(Duration.ofSeconds(2))
                .atMost(Duration.ofSeconds(5))
                .until(() -> LocalStackSupport.readAll(stream).isEmpty());
    }

    @Test
    @Deployment(resources = "bpmn/put-record-delegate.bpmn")
    void immediateModeReturnsShardAndSequenceNumber() {
        String stream = LocalStackSupport.createStream("immediate", 1);

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "put-record-delegate",
                        Variables.putValue("stream", stream)
                                .putValue("payload", "now")
                                .putValue("partition", "k")
                                .putValue("mode", "IMMEDIATE"));

        List<Record> records = LocalStackSupport.readAll(stream);
        assertThat(records).hasSize(1);
        assertThat(historic(instance, "kinesisSequenceNumber"))
                .isEqualTo(records.get(0).sequenceNumber());
        assertThat((String) historic(instance, "kinesisShardId")).startsWith("shardId-");
    }

    @Test
    @Deployment(resources = "bpmn/put-record-delegate.bpmn")
    void afterCommitDelegateWritesNoResult() {
        String stream = LocalStackSupport.createStream("delegate", 1);

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "put-record-delegate",
                        Variables.putValue("stream", stream)
                                .putValue("payload", "later")
                                .putValue("partition", "k"));

        assertThat(LocalStackSupport.texts(LocalStackSupport.awaitRecords(stream, 1)))
                .containsExactly("later");
        assertThat(historic(instance, "kinesisShardId")).isNull();
    }

    @Test
    @Deployment(resources = "bpmn/put-records.bpmn")
    void connectorPutsABatchAfterCommit() {
        String stream = LocalStackSupport.createStream("batch", 2);

        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "put-records",
                        Variables.putValue("stream", stream)
                                .putValue("partition", "default-key")
                                .putValue(
                                        "records",
                                        List.of(Map.of("data", "a", "partitionKey", "k1"), Map.of("data", "b"), "c")));

        assertThat(LocalStackSupport.texts(LocalStackSupport.awaitRecords(stream, 3)))
                .containsExactlyInAnyOrder("a", "b", "c");
    }

    @Test
    @Deployment(resources = "bpmn/put-records-delegate.bpmn")
    void immediateBatchReportsTheCount() {
        String stream = LocalStackSupport.createStream("batchnow", 1);

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "put-records-delegate",
                        Variables.putValue("stream", stream)
                                .putValue("partition", "k")
                                .putValue("mode", "IMMEDIATE")
                                .putValue("records", List.of("a", "b")));

        assertThat(LocalStackSupport.texts(LocalStackSupport.readAll(stream))).containsExactly("a", "b");
        assertThat(((Number) historic(instance, "kinesisRecordCount")).intValue())
                .isEqualTo(2);
    }

    @Test
    @Deployment(resources = "bpmn/put-record-delegate.bpmn")
    void hostileValuesNeverAppearInTheFailure() {
        String hostile = "evil\"; DROP TABLE x;--<script>";
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "put-record-delegate",
                                Variables.putValue("stream", hostile)
                                        .putValue("payload", "x")
                                        .putValue("partition", "k")
                                        .putValue("mode", "IMMEDIATE")))
                .satisfies(
                        e -> assertThat(chain(e)).doesNotContain("DROP TABLE").doesNotContain("evil"));
    }

    @Test
    @Deployment(resources = "bpmn/put-record-delegate.bpmn")
    void aMissingStreamFailsTheStepWithoutQuotingTheData() {
        String secretPayload = "payload-with-secret-4711";
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "put-record-delegate",
                                Variables.putValue("stream", "does-not-exist")
                                        .putValue("payload", secretPayload)
                                        .putValue("partition", "k")
                                        .putValue("mode", "IMMEDIATE")))
                .satisfies(
                        e -> assertThat(chain(e)).doesNotContain(secretPayload).contains("ResourceNotFoundException"));
        // the failed step left no instance behind
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/put-record-unknown-param.bpmn")
    void theConnectorRefusesAnUnknownParameterBeforeThePut() {
        String stream = LocalStackSupport.createStream("unknown", 1);

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "put-record-unknown",
                                Variables.putValue("stream", stream)
                                        .putValue("payload", "x")
                                        .putValue("partition", "k")))
                .satisfies(e -> assertThat(chain(e)).contains("Unknown parameter 'foo'"));
        org.awaitility.Awaitility.await()
                .during(Duration.ofSeconds(2))
                .atMost(Duration.ofSeconds(5))
                .until(() -> LocalStackSupport.readAll(stream).isEmpty());
    }

    @Test
    @Deployment(resources = "bpmn/put-record-delegate-token.bpmn")
    void theDelegateRefusesALocalVariableNamedLikeACredentialWithoutShowingItsValue() {
        String stream = LocalStackSupport.createStream("token", 1);
        String secret = "tok-secret-value-31337";

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "put-record-delegate-token",
                                Variables.putValue("stream", stream)
                                        .putValue("payload", "x")
                                        .putValue("partition", "k")
                                        .putValue("secretToken", secret)))
                .satisfies(e -> assertThat(chain(e))
                        .contains("the variable 'token' looks like a credential")
                        .doesNotContain(secret));
        org.awaitility.Awaitility.await()
                .during(Duration.ofSeconds(2))
                .atMost(Duration.ofSeconds(5))
                .until(() -> LocalStackSupport.readAll(stream).isEmpty());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {"dynamoDbEndpoint", "dynamo-db-endpoint", "dynamodb-endpoint", "dynamo_db_endpoint", "Token"})
    void endpointAndCredentialNamesAreRefusedInEverySpelling(String name) {
        assertThatThrownBy(() -> io.github.kthoms.operaton.connector.awskinesis.internal.Params.refuseCredentialNames(
                        "kinesis-put-record", List.of("stream", name)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'" + name + "'");
    }
}
