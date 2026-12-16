/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.smb.SmbContainerSupport;
import io.github.kthoms.operaton.connector.smb.SmbResults.Entry;
import io.github.kthoms.operaton.connector.smb.SmbResults.EntryType;
import io.github.kthoms.operaton.connector.smb.SmbServer;
import io.github.kthoms.operaton.connector.smb.SmbServerConfig;
import io.github.kthoms.operaton.connector.smb.SmbSession;
import io.github.kthoms.operaton.connector.smb.SmbSession.ListOptions;
import io.github.kthoms.operaton.connector.smb.inbound.SmbInboundSettings.Completion;
import io.github.kthoms.operaton.connector.smb.inbound.SmbInboundSettings.Content;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.value.FileValue;

/** The inbound poller against a real SMB server and an embedded engine. */
@Deployment(resources = "bpmn/inbound-processes.bpmn")
class SmbInboundPollerTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    static SmbServer server;

    @BeforeAll
    static void connect() {
        SmbContainerSupport.ensureStarted();
        SmbServerConfig config = SmbContainerSupport.demo();
        config.setMaxDownloadBytes(1024 * 1024);
        server = new SmbServer("demo", config);
    }

    @AfterAll
    static void close() {
        server.close();
    }

    /** A fresh watched directory per test, with its archive and failed siblings. */
    private record Dirs(String root) {
        String in() {
            return root + "/in";
        }

        String archive() {
            return root + "/archive";
        }

        String failed() {
            return root + "/failed";
        }
    }

    private static Dirs dirs() {
        return new Dirs("/" + UUID.randomUUID().toString().substring(0, 8));
    }

    private static RuntimeService runtime() {
        return engine.getRuntimeService();
    }

    private static SmbInboundSettings.Builder settings(Dirs d) {
        return SmbInboundSettings.builder("test")
                .directory(d.in())
                .stablePolls(1)
                .completion(Completion.MOVE)
                .processedDirectory(d.archive())
                .failedDirectory(d.failed())
                .processDefinitionKey("order-file");
    }

    private static SmbInboundPoller poller(SmbInboundSettings settings) {
        return new SmbInboundPoller(server, settings, runtime());
    }

    private static void upload(String path, String content) {
        try (SmbSession s = server.open()) {
            s.put(path, content.getBytes(StandardCharsets.UTF_8), true, true, true);
        }
    }

    private static List<String> names(String dir) {
        try (SmbSession s = server.open()) {
            if (!s.exists(dir)) {
                return List.of();
            }
            return s.list(dir, new ListOptions(e -> true, 1, EnumSet.of(EntryType.FILE), 100)).entries().stream()
                    .map(Entry::name)
                    .sorted()
                    .toList();
        }
    }

    private static long instances(String key) {
        return runtime().createProcessInstanceQuery().processDefinitionKey(key).count();
    }

    @Test
    void startsAProcessWithTheFileAndMovesItAfterwards() throws Exception {
        Dirs d = dirs();
        upload(d.in() + "/order-1001.csv", "id;qty\n1;2\n");
        SmbInboundPoller poller = poller(settings(d)
                .glob("order-*.csv")
                .businessKeyPattern("order-(\\d+)\\.csv")
                .build());

        assertThat(poller.pollOnce()).isEqualTo(1);

        ProcessInstance instance = runtime()
                .createProcessInstanceQuery()
                .processDefinitionKey("order-file")
                .singleResult();
        assertThat(instance.getBusinessKey()).isEqualTo("1001");
        assertThat(runtime().getVariable(instance.getId(), "smbFileName")).isEqualTo("order-1001.csv");
        assertThat(runtime().getVariable(instance.getId(), "smbPath"))
                .isEqualTo((d.in() + "/order-1001.csv").substring(1));
        assertThat(runtime().getVariable(instance.getId(), "smbSize")).isEqualTo(11L);
        assertThat(runtime().getVariable(instance.getId(), "smbServer")).isEqualTo("demo");
        FileValue file = runtime().getVariableTyped(instance.getId(), "smbFile");
        assertThat(file.getFilename()).isEqualTo("order-1001.csv");
        assertThat(file.getMimeType()).isEqualTo("text/csv");
        try (InputStream in = file.getValue()) {
            assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo("id;qty\n1;2\n");
        }
        assertThat(names(d.in())).isEmpty();
        assertThat(names(d.archive())).containsExactly("order-1001.csv");
        // handled once
        assertThat(poller.pollOnce()).isZero();
        assertThat(instances("order-file")).isEqualTo(1);
        assertThat(poller.processedCount()).isEqualTo(1);
    }

    @Test
    void theFileStaysUntilTheEngineCallSucceeds() {
        Dirs d = dirs();
        upload(d.in() + "/a.csv", "x");
        SmbInboundPoller poller = poller(
                settings(d).processDefinitionKey("not-deployed").maxAttempts(3).build());

        assertThat(poller.pollOnce()).isZero();
        assertThat(poller.pollOnce()).isZero();
        assertThat(names(d.in())).containsExactly("a.csv");
        assertThat(names(d.failed())).isEmpty();
        assertThat(poller.failedCount()).isEqualTo(2);

        // third failure: quarantined, no longer retried
        assertThat(poller.pollOnce()).isZero();
        assertThat(names(d.in())).isEmpty();
        assertThat(names(d.failed())).containsExactly("a.csv");
        assertThat(poller.failedCount()).isEqualTo(3);
        assertThat(poller.pollOnce()).isZero();
        assertThat(poller.failedCount()).isEqualTo(3);
        assertThat(runtime().createProcessInstanceQuery().count()).isZero();
    }

    @Test
    void withoutAFailedDirectoryAFailedFileIsRenamed() {
        Dirs d = dirs();
        upload(d.in() + "/a.csv", "x");
        SmbInboundPoller poller = poller(settings(d)
                .failedDirectory(null)
                .processDefinitionKey("not-deployed")
                .maxAttempts(1)
                .build());
        poller.pollOnce();
        assertThat(names(d.in())).containsExactly("a.csv.failed");
        assertThat(poller.pollOnce()).isZero();
        assertThat(poller.failedCount()).isEqualTo(1);
    }

    @Test
    void aFileThatIsStillGrowingIsNotPickedUp() {
        Dirs d = dirs();
        upload(d.in() + "/feed.csv", "1234567890");
        SmbInboundPoller poller = poller(settings(d).stablePolls(2).build());

        assertThat(poller.pollOnce()).isZero(); // first sight
        upload(d.in() + "/feed.csv", "1234567890-more-data-arrived");
        assertThat(poller.pollOnce()).isZero(); // size changed: stability restarts
        assertThat(instances("order-file")).isZero();
        assertThat(names(d.in())).containsExactly("feed.csv");
        assertThat(poller.pollOnce()).isEqualTo(1); // unchanged between two polls
        assertThat(names(d.archive())).containsExactly("feed.csv");
        ProcessInstance instance = runtime().createProcessInstanceQuery().singleResult();
        assertThat(runtime().getVariable(instance.getId(), "smbSize")).isEqualTo(28L);
    }

    @Test
    void temporaryMarkedAndNonMatchingFilesAreIgnored() {
        Dirs d = dirs();
        upload(d.in() + "/a.csv.part", "x");
        upload(d.in() + "/b.csv.processed", "x");
        upload(d.in() + "/c.csv.failed", "x");
        upload(d.in() + "/readme.txt", "x");
        SmbInboundPoller poller =
                poller(settings(d).glob("*.csv*").regex(".*\\.csv").build());
        assertThat(poller.pollOnce()).isZero();
        assertThat(poller.failedCount()).isZero();
        assertThat(names(d.in())).hasSize(4);
    }

    @Test
    void aFileNameThatDoesNotMatchTheBusinessKeyPatternFails() {
        Dirs d = dirs();
        upload(d.in() + "/other.csv", "x");
        SmbInboundPoller poller =
                poller(settings(d).businessKeyPattern("order-(\\d+)").build());
        assertThat(poller.pollOnce()).isZero();
        assertThat(poller.failedCount()).isEqualTo(1);
        assertThat(names(d.in())).containsExactly("other.csv");
    }

    @Test
    void metadataOnlyDoesNotLoadTheFile() {
        Dirs d = dirs();
        upload(d.in() + "/m.csv", "abc");
        SmbInboundPoller poller = poller(settings(d).content(Content.METADATA).build());
        assertThat(poller.pollOnce()).isEqualTo(1);
        ProcessInstance instance = runtime().createProcessInstanceQuery().singleResult();
        assertThat(runtime().getVariable(instance.getId(), "smbFile")).isNull();
        assertThat(runtime().getVariable(instance.getId(), "smbSize")).isEqualTo(3L);
        assertThat(runtime().getVariable(instance.getId(), "smbModifiedTime")).isNotNull();
        assertThat(instance.getBusinessKey()).isEqualTo("m.csv");
    }

    @Test
    void aFileAboveTheSizeLimitIsNotLoadedAndNotMoved() {
        Dirs d = dirs();
        upload(d.in() + "/big.csv", "0123456789");
        SmbInboundPoller poller = poller(settings(d).maxFileSize(5L).build());
        assertThat(poller.pollOnce()).isZero();
        assertThat(poller.failedCount()).isEqualTo(1);
        assertThat(names(d.in())).containsExactly("big.csv");
        assertThat(instances("order-file")).isZero();
    }

    @Test
    void deleteAndMarkCompletion() {
        Dirs d = dirs();
        upload(d.in() + "/del.csv", "x");
        assertThat(poller(settings(d).completion(Completion.DELETE).build()).pollOnce())
                .isEqualTo(1);
        assertThat(names(d.in())).isEmpty();

        upload(d.in() + "/mark.csv", "x");
        SmbInboundPoller marker = poller(settings(d).completion(Completion.MARK).build());
        assertThat(marker.pollOnce()).isEqualTo(1);
        assertThat(names(d.in())).containsExactly("mark.csv.processed");
        assertThat(marker.pollOnce()).isZero();
        assertThat(instances("order-file")).isEqualTo(2);
    }

    @Test
    void aTakenArchiveNameIsNeverOverwritten() {
        Dirs d = dirs();
        upload(d.archive() + "/same.csv", "old");
        upload(d.in() + "/same.csv", "new");
        assertThat(poller(settings(d).build()).pollOnce()).isEqualTo(1);
        List<String> archived = names(d.archive());
        assertThat(archived).hasSize(2).contains("same.csv");
    }

    @Test
    void aFailedCompletionDoesNotStartTheProcessAgain() {
        Dirs d = dirs();
        upload(d.in() + "/x.csv", "x");
        // a plain file where the processed directory should be created: the completion cannot succeed
        String blocker = d.in() + "-blocker";
        upload(blocker, "not a directory");
        SmbInboundPoller poller =
                poller(settings(d).processedDirectory(blocker + "/archive").build());
        assertThat(poller.pollOnce()).isZero();
        assertThat(poller.pollOnce()).isZero();
        assertThat(poller.pollOnce()).isZero();
        assertThat(instances("order-file")).isEqualTo(1);
        assertThat(poller.failedCount()).isEqualTo(3);
        // the claim stays with the file: this node dispatched it and only retries its completion
        assertThat(names(d.in())).containsExactlyInAnyOrder("x.csv", "x.csv.claim");
    }

    @Test
    void correlatesAMessageToARunningProcessByBusinessKey() {
        Dirs d = dirs();
        runtime().startProcessInstanceByKey("order-waiting", "upd-1");
        upload(d.in() + "/upd-1", "payload");
        SmbInboundPoller poller = poller(settings(d)
                .processDefinitionKey(null)
                .messageName("file-update")
                .build());
        assertThat(poller.pollOnce()).isEqualTo(1);
        assertThat(instances("order-waiting")).isZero();
        assertThat(names(d.archive())).containsExactly("upd-1");

        // no instance with that key: the message cannot be correlated and the file stays
        upload(d.in() + "/unknown", "payload");
        assertThat(poller.pollOnce()).isZero();
        assertThat(names(d.in())).containsExactly("unknown");
    }

    @Test
    void aCorrelationNeverStartsAProcessThroughAMessageStartEvent() {
        Dirs d = dirs();
        upload(d.in() + "/new.csv", "x");
        SmbInboundPoller poller = poller(settings(d)
                .processDefinitionKey(null)
                .messageName("file-arrived")
                .build());
        assertThat(poller.pollOnce()).isZero();
        assertThat(poller.failedCount()).isEqualTo(1);
        assertThat(instances("order-message-start")).isZero();
        assertThat(names(d.in())).containsExactly("new.csv");
    }

    @Test
    void withAStartAndACatchEventOfTheSameMessageOnlyTheCatchEventIsReached() {
        Dirs d = dirs();
        runtime().startProcessInstanceByKey("both-waiting", "b1");
        upload(d.in() + "/b1", "x");
        upload(d.in() + "/b2", "x");
        SmbInboundPoller poller = poller(
                settings(d).processDefinitionKey(null).messageName("file-both").build());
        assertThat(poller.pollOnce()).isEqualTo(1);
        // b1 continued the waiting instance; b2 had none and failed instead of starting one via the start event
        assertThat(instances("both-waiting")).isZero();
        assertThat(instances("both-by-message")).isZero();
        assertThat(names(d.archive())).containsExactly("b1");
        assertThat(names(d.in())).containsExactly("b2");
    }

    @Test
    void thePollerRefusesToStartOnAnEngineWithAnotherCorrelationBuilder() {
        // an engine with another builder class cannot be built from the supported versions, so the runtime service
        // is a stand-in that returns a foreign builder; nothing else of the engine is called
        MessageCorrelationBuilder foreign = (MessageCorrelationBuilder) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {MessageCorrelationBuilder.class},
                (proxy, method, args) -> {
                    throw new UnsupportedOperationException("not part of this test: " + method.getName());
                });
        RuntimeService foreignRuntime = (RuntimeService) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {RuntimeService.class}, (proxy, method, args) -> {
                    if (method.getName().equals("createMessageCorrelation")) {
                        return foreign;
                    }
                    throw new UnsupportedOperationException("not part of this test: " + method.getName());
                });
        SmbInboundPoller poller = new SmbInboundPoller(
                server,
                settings(dirs())
                        .processDefinitionKey(null)
                        .messageName("file-both")
                        .build(),
                foreignRuntime);
        assertThatThrownBy(poller::start)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("can be restricted to waiting executions");
        assertThat(poller.isRunning()).isFalse();
    }

    @Test
    void withMessageAndProcessAFileContinuesARunningInstanceOrStartsANewOne() {
        Dirs d = dirs();
        runtime().startProcessInstanceByKey("order-waiting", "k1");
        SmbInboundPoller poller = poller(settings(d)
                .processDefinitionKey("order-waiting")
                .messageName("file-update")
                .build());
        upload(d.in() + "/k1", "x");
        upload(d.in() + "/k2", "x");
        assertThat(poller.pollOnce()).isEqualTo(2);
        // k1 was continued (finished), k2 started a new instance that waits
        assertThat(runtime()
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("k1")
                        .count())
                .isZero();
        assertThat(runtime()
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("k2")
                        .count())
                .isEqualTo(1);
    }

    @Test
    void theBatchSizeLimitsAPoll() {
        Dirs d = dirs();
        for (int i = 0; i < 5; i++) {
            upload(d.in() + "/f" + i + ".csv", "x");
        }
        SmbInboundPoller poller = poller(settings(d).batchSize(2).build());
        assertThat(poller.pollOnce()).isEqualTo(2);
        assertThat(names(d.in())).hasSize(3);
        assertThat(poller.pollOnce()).isEqualTo(2);
        assertThat(poller.pollOnce()).isEqualTo(1);
    }

    @Test
    void theScheduledPollerPicksUpFilesUntilItIsClosed() {
        Dirs d = dirs();
        SmbInboundPoller poller = poller(
                settings(d).pollInterval(Duration.ofMillis(200)).stablePolls(2).build());
        poller.start();
        try {
            upload(d.in() + "/late.csv", "x");
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                assertThat(instances("order-file")).isEqualTo(1);
                assertThat(names(d.archive())).containsExactly("late.csv");
            });
        } finally {
            poller.close();
        }
        assertThat(poller.isRunning()).isFalse();
    }

    @Test
    void anUnreachableServerFailsThePoll() {
        Dirs d = dirs();
        SmbServerConfig config = SmbContainerSupport.demo();
        config.setPort(1);
        try (SmbServer down = new SmbServer("down", config)) {
            SmbInboundPoller poller = new SmbInboundPoller(down, settings(d).build(), runtime());
            org.assertj.core.api.Assertions.assertThatThrownBy(poller::pollOnce)
                    .hasMessageContaining("Cannot connect to SMB server 'down'");
        }
    }

    @Test
    void invalidSettingsAreRefused() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> SmbInboundSettings.builder("x").build())
                .hasMessageContaining("'directory' is required");
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> SmbInboundSettings.builder("x").directory("/in").build())
                .hasMessageContaining("processDefinitionKey");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> SmbInboundSettings.builder("x")
                        .directory("/in")
                        .processDefinitionKey("p")
                        .build())
                .hasMessageContaining("MOVE needs 'processedDirectory'");
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> settings(dirs()).businessKeyPattern("nogroup").build())
                .hasMessageContaining("capturing group");
    }

    @Test
    void directoriesThatLeaveTheShareAreRefusedAndPathsAreNormalised() {
        for (String hostile : new String[] {"../x", "/in/../../x", "\\\\server\\share", "C:/x"}) {
            org.assertj.core.api.Assertions.assertThatThrownBy(
                            () -> settings(dirs()).directory(hostile).build())
                    .hasMessageContaining("Invalid inbound SMB setting 'directory'")
                    .hasMessageContaining("cannot leave it");
            org.assertj.core.api.Assertions.assertThatThrownBy(
                            () -> settings(dirs()).processedDirectory(hostile).build())
                    .hasMessageContaining("Invalid inbound SMB setting 'processedDirectory'");
            org.assertj.core.api.Assertions.assertThatThrownBy(
                            () -> settings(dirs()).failedDirectory(hostile).build())
                    .hasMessageContaining("Invalid inbound SMB setting 'failedDirectory'");
        }
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> settings(dirs()).processedDirectory("/").build())
                .hasMessageContaining("the root of the share is not a valid value");
        assertThat(settings(dirs()).directory("\\in\\sub\\").build().directory())
                .isEqualTo("in/sub");
        assertThat(settings(dirs()).directory("/").build().directory()).isEmpty();
    }

    @Test
    void filesThePollerDiscardsDoNotUseUpTheListingCap() {
        Dirs d = dirs();
        SmbServerConfig config = SmbContainerSupport.demo();
        config.setMaxListEntries(2);
        // three finished files (marked, failed, temporary) sort before the new one and exceed the cap of two
        upload(d.in() + "/a1.csv.processed", "x");
        upload(d.in() + "/a2.csv.failed", "x");
        upload(d.in() + "/a3.csv.part", "x");
        upload(d.in() + "/a4.csv.claim", "x");
        upload(d.archive() + "/a0.csv", "old");
        upload(d.in() + "/z-new.csv", "new");
        try (SmbServer small = new SmbServer("small", config)) {
            SmbInboundPoller poller = new SmbInboundPoller(
                    small, settings(d).depth(3).processedDirectory(d.archive()).build(), runtime());
            assertThat(poller.pollOnce()).isEqualTo(1);
        }
        assertThat(names(d.in())).doesNotContain("z-new.csv");
        assertThat(names(d.archive())).contains("z-new.csv", "a0.csv");
    }

    @Test
    void twoNodesOnOneShareDispatchEveryFileOnce() throws Exception {
        Dirs d = dirs();
        int files = 12;
        for (int i = 0; i < files; i++) {
            upload(d.in() + "/f" + i + ".csv", "payload " + i);
        }
        try (SmbServer one = new SmbServer("node-1", SmbContainerSupport.demo());
                SmbServer two = new SmbServer("node-2", SmbContainerSupport.demo());
                SmbInboundPoller first = new SmbInboundPoller(one, settings(d).build(), runtime());
                SmbInboundPoller second = new SmbInboundPoller(two, settings(d).build(), runtime())) {
            java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
            try {
                java.util.concurrent.CyclicBarrier barrier = new java.util.concurrent.CyclicBarrier(2);
                var a = pool.submit(() -> {
                    barrier.await();
                    return first.pollOnce();
                });
                var b = pool.submit(() -> {
                    barrier.await();
                    return second.pollOnce();
                });
                // each file is routed by one node only; a node that lost the claim does not count it
                assertThat(a.get() + b.get()).isEqualTo(files);
            } finally {
                pool.shutdownNow();
            }
        }
        assertThat(instances("order-file")).isEqualTo(files);
        assertThat(names(d.in())).as("no file and no claim is left").isEmpty();
        assertThat(names(d.archive())).hasSize(files);
    }

    @Test
    void aClaimLeftByADeadNodeExpiresAndAFreshOneIsRespected() {
        Dirs d = dirs();
        upload(d.in() + "/x.csv", "x");
        upload(d.in() + "/x.csv.claim", "dead-node");
        // fresh claim: another node is working on it
        assertThat(poller(settings(d).build()).pollOnce()).isZero();
        assertThat(instances("order-file")).isZero();
        // the same claim is older than the timeout for a poller that allows 1 ms
        SmbInboundPoller impatient = poller(settings(d)
                .pollInterval(java.time.Duration.ofMillis(1))
                .claimTimeout(java.time.Duration.ofMillis(2))
                .build());
        await().atMost(java.time.Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(impatient.pollOnce()).isEqualTo(1));
        assertThat(instances("order-file")).isEqualTo(1);
        assertThat(names(d.in())).isEmpty();
    }

    @Test
    void aNodeRenewsItsClaimWhileItRetriesACompletionAndDropsAFileThatWasTakenOver() throws Exception {
        Dirs d = dirs();
        upload(d.in() + "/x.csv", "x");
        String blocker = d.in() + "-blocker";
        upload(blocker, "not a directory");
        SmbInboundPoller node = poller(settings(d)
                .processedDirectory(blocker + "/archive")
                .failedDirectory(blocker + "/failed")
                .build());
        assertThat(node.pollOnce()).isZero(); // dispatched, completion fails, claim kept
        java.time.Instant first;
        try (SmbSession s = server.open()) {
            first = s.stat(d.in() + "/x.csv.claim").modifiedTime();
        }
        // every retry refreshes the claim, so it does not age while the node still works on the file
        await().atMost(java.time.Duration.ofSeconds(20)).untilAsserted(() -> {
            node.pollOnce();
            try (SmbSession s = server.open()) {
                assertThat(s.stat(d.in() + "/x.csv.claim").modifiedTime()).isAfter(first);
            }
        });
        assertThat(instances("order-file")).isEqualTo(1);

        // another node takes the file over: this node drops it, once, instead of failing on it forever
        long failedBefore = node.failedCount();
        try (SmbSession s = server.open()) {
            s.put(d.in() + "/x.csv.claim", "other-node".getBytes(StandardCharsets.UTF_8), false, false, true);
        }
        assertThat(node.pollOnce()).isZero();
        assertThat(node.pollOnce()).isZero();
        assertThat(node.failedCount()).isEqualTo(failedBefore);
        assertThat(instances("order-file")).isEqualTo(1);
    }

    @Test
    void theClaimTimeoutMustCoverTheRenewalByPolls() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> settings(dirs())
                        .pollInterval(java.time.Duration.ofSeconds(30))
                        .claimTimeout(java.time.Duration.ofSeconds(59))
                        .build())
                .hasMessageContaining("'claimTimeout' must be at least twice the 'pollInterval'");
        settings(dirs())
                .pollInterval(java.time.Duration.ofSeconds(30))
                .claimTimeout(java.time.Duration.ofSeconds(60))
                .build();
    }
}
