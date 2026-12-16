/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.sftp.SftpContainerSupport;
import io.github.kthoms.operaton.connector.sftp.SftpResults.Entry;
import io.github.kthoms.operaton.connector.sftp.SftpResults.EntryType;
import io.github.kthoms.operaton.connector.sftp.SftpServer;
import io.github.kthoms.operaton.connector.sftp.SftpServerConfig;
import io.github.kthoms.operaton.connector.sftp.SftpSession;
import io.github.kthoms.operaton.connector.sftp.SftpSession.ListOptions;
import io.github.kthoms.operaton.connector.sftp.inbound.SftpInboundSettings.Completion;
import io.github.kthoms.operaton.connector.sftp.inbound.SftpInboundSettings.Content;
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

/** The inbound poller against a real SFTP server and an embedded engine. */
@Deployment(resources = "bpmn/inbound-processes.bpmn")
class SftpInboundPollerTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    static SftpServer server;

    @BeforeAll
    static void connect() {
        SftpContainerSupport.ensureStarted();
        SftpServerConfig config = SftpContainerSupport.demo();
        config.setMaxDownloadBytes(1024 * 1024);
        server = new SftpServer("demo", config);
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
        return new Dirs("/data/" + UUID.randomUUID().toString().substring(0, 8));
    }

    private static RuntimeService runtime() {
        return engine.getRuntimeService();
    }

    private static SftpInboundSettings.Builder settings(Dirs d) {
        return SftpInboundSettings.builder("test")
                .directory(d.in())
                .stablePolls(1)
                .completion(Completion.MOVE)
                .processedDirectory(d.archive())
                .failedDirectory(d.failed())
                .processDefinitionKey("order-file");
    }

    private static SftpInboundPoller poller(SftpInboundSettings settings) {
        return new SftpInboundPoller(server, settings, runtime());
    }

    private static void upload(String path, String content) {
        try (SftpSession s = server.open()) {
            s.put(path, content.getBytes(StandardCharsets.UTF_8), true, true, true, null);
        }
    }

    private static List<String> names(String dir) {
        try (SftpSession s = server.open()) {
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
        SftpInboundPoller poller = poller(settings(d)
                .glob("order-*.csv")
                .businessKeyPattern("order-(\\d+)\\.csv")
                .build());

        assertThat(poller.pollOnce()).isEqualTo(1);

        ProcessInstance instance = runtime()
                .createProcessInstanceQuery()
                .processDefinitionKey("order-file")
                .singleResult();
        assertThat(instance.getBusinessKey()).isEqualTo("1001");
        assertThat(runtime().getVariable(instance.getId(), "sftpFileName")).isEqualTo("order-1001.csv");
        assertThat(runtime().getVariable(instance.getId(), "sftpPath")).isEqualTo(d.in() + "/order-1001.csv");
        assertThat(runtime().getVariable(instance.getId(), "sftpSize")).isEqualTo(11L);
        assertThat(runtime().getVariable(instance.getId(), "sftpServer")).isEqualTo("demo");
        FileValue file = runtime().getVariableTyped(instance.getId(), "sftpFile");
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
        SftpInboundPoller poller = poller(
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
        SftpInboundPoller poller = poller(settings(d)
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
        SftpInboundPoller poller = poller(settings(d).stablePolls(2).build());

        assertThat(poller.pollOnce()).isZero(); // first sight
        upload(d.in() + "/feed.csv", "1234567890-more-data-arrived");
        assertThat(poller.pollOnce()).isZero(); // size changed: stability restarts
        assertThat(instances("order-file")).isZero();
        assertThat(names(d.in())).containsExactly("feed.csv");
        assertThat(poller.pollOnce()).isEqualTo(1); // unchanged between two polls
        assertThat(names(d.archive())).containsExactly("feed.csv");
        ProcessInstance instance = runtime().createProcessInstanceQuery().singleResult();
        assertThat(runtime().getVariable(instance.getId(), "sftpSize")).isEqualTo(28L);
    }

    @Test
    void temporaryMarkedAndNonMatchingFilesAreIgnored() {
        Dirs d = dirs();
        upload(d.in() + "/a.csv.part", "x");
        upload(d.in() + "/b.csv.processed", "x");
        upload(d.in() + "/c.csv.failed", "x");
        upload(d.in() + "/readme.txt", "x");
        SftpInboundPoller poller =
                poller(settings(d).glob("*.csv*").regex(".*\\.csv").build());
        assertThat(poller.pollOnce()).isZero();
        assertThat(poller.failedCount()).isZero();
        assertThat(names(d.in())).hasSize(4);
    }

    @Test
    void aFileNameThatDoesNotMatchTheBusinessKeyPatternFails() {
        Dirs d = dirs();
        upload(d.in() + "/other.csv", "x");
        SftpInboundPoller poller =
                poller(settings(d).businessKeyPattern("order-(\\d+)").build());
        assertThat(poller.pollOnce()).isZero();
        assertThat(poller.failedCount()).isEqualTo(1);
        assertThat(names(d.in())).containsExactly("other.csv");
    }

    @Test
    void metadataOnlyDoesNotLoadTheFile() {
        Dirs d = dirs();
        upload(d.in() + "/m.csv", "abc");
        SftpInboundPoller poller = poller(settings(d).content(Content.METADATA).build());
        assertThat(poller.pollOnce()).isEqualTo(1);
        ProcessInstance instance = runtime().createProcessInstanceQuery().singleResult();
        assertThat(runtime().getVariable(instance.getId(), "sftpFile")).isNull();
        assertThat(runtime().getVariable(instance.getId(), "sftpSize")).isEqualTo(3L);
        assertThat(runtime().getVariable(instance.getId(), "sftpModifiedTime")).isNotNull();
        assertThat(instance.getBusinessKey()).isEqualTo("m.csv");
    }

    @Test
    void aFileAboveTheSizeLimitIsNotLoadedAndNotMoved() {
        Dirs d = dirs();
        upload(d.in() + "/big.csv", "0123456789");
        SftpInboundPoller poller = poller(settings(d).maxFileSize(5L).build());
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
        SftpInboundPoller marker =
                poller(settings(d).completion(Completion.MARK).build());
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
        // the chroot root is not writable, so the processed directory cannot be created
        SftpInboundPoller poller =
                poller(settings(d).processedDirectory("/forbidden/archive").build());
        assertThat(poller.pollOnce()).isZero();
        assertThat(poller.pollOnce()).isZero();
        assertThat(poller.pollOnce()).isZero();
        assertThat(instances("order-file")).isEqualTo(1);
        assertThat(poller.failedCount()).isEqualTo(3);
        // the file keeps the name of its claim: no other node and no later poll dispatches it again
        assertThat(names(d.in()))
                .singleElement()
                .satisfies(name -> assertThat(name).matches("x\\.csv\\.claim-[0-9a-f]{8}-\\d+"));
    }

    @Test
    void markedProcessedAndPartialFilesDoNotCrowdNewFilesOutOfAFullListing() {
        Dirs d = dirs();
        SftpServerConfig config = SftpContainerSupport.demo();
        config.setMaxListEntries(3);
        try (SftpServer small = new SftpServer("small", config)) {
            SftpInboundSettings settings = settings(d).build();
            // five files the poller ignores sort before the one it must pick up, and there are more of them than
            // the server's max-list-entries
            for (int i = 0; i < 4; i++) {
                upload(d.in() + "/a" + i + ".csv" + settings.markSuffix(), "x");
            }
            upload(d.in() + "/a4.csv.part", "x");
            upload(d.in() + "/z.csv", "x");
            SftpInboundPoller poller = new SftpInboundPoller(small, settings, runtime());

            assertThat(poller.pollOnce()).isEqualTo(1);

            assertThat(instances("order-file")).isEqualTo(1);
            assertThat(names(d.archive())).containsExactly("z.csv");
        }
    }

    @Test
    void aStaleClaimIsTakenOverAndAFreshOneIsLeftAlone() {
        Dirs d = dirs();
        long hourAgo = System.currentTimeMillis() - 3_600_000;
        // the claimants crashed: their claim names no longer match the glob, which must not matter
        upload(d.in() + "/stale.csv.claim-deadbeef-" + hourAgo, "x");
        String fresh = "fresh.csv.claim-cafebabe-" + System.currentTimeMillis();
        upload(d.in() + "/" + fresh, "x");
        SftpInboundPoller poller = poller(settings(d).glob("*.csv").build());

        assertThat(poller.pollOnce()).isZero(); // takes the stale claim over: the file has its name back
        assertThat(names(d.in())).containsExactlyInAnyOrder("stale.csv", fresh);
        assertThat(poller.pollOnce()).isEqualTo(1); // and now dispatches it
        assertThat(instances("order-file")).isEqualTo(1);
        assertThat(names(d.archive())).containsExactly("stale.csv");
        assertThat(names(d.in())).containsExactly(fresh);
    }

    @Test
    void aStaleClaimOfAFileOutsideTheGlobOrInTheProcessedDirectoryIsLeftAlone() {
        Dirs d = dirs();
        long hourAgo = System.currentTimeMillis() - 3_600_000;
        String other = "other.txt.claim-deadbeef-" + hourAgo;
        String archived = "old.csv.claim-deadbeef-" + hourAgo;
        upload(d.in() + "/" + other, "x");
        upload(d.archive() + "/" + archived, "x");
        // the processed directory lies below the watched one for this test
        SftpInboundPoller poller =
                poller(settings(d).directory(d.root()).glob("*.csv").depth(3).build());
        assertThat(poller.pollOnce()).isZero();
        assertThat(poller.pollOnce()).isZero();
        assertThat(names(d.in())).containsExactly(other);
        assertThat(names(d.archive())).containsExactly(archived);
    }

    @Test
    void aStaleClaimWhoseOriginalNameIsTakenAgainIsReleasedUnderAnotherName() {
        Dirs d = dirs();
        upload(d.in() + "/dup.csv", "new");
        upload(d.in() + "/dup.csv.claim-deadbeef-" + (System.currentTimeMillis() - 3_600_000), "old");
        SftpInboundPoller poller = poller(settings(d).build());
        // the first poll takes the claim over and dispatches dup.csv; the released file follows in the next one
        poller.pollOnce();
        poller.pollOnce();
        assertThat(instances("order-file")).isEqualTo(2);
        assertThat(names(d.in())).isEmpty();
        assertThat(names(d.archive())).hasSize(2);
    }

    @Test
    void aLiveClaimIsRenewedWhileItsCompletionIsRetried() throws Exception {
        Dirs d = dirs();
        upload(d.in() + "/x.csv", "x");
        SftpInboundPoller poller =
                poller(settings(d).processedDirectory("/forbidden/archive").build());
        poller.pollOnce();
        String first = names(d.in()).get(0);
        Thread.sleep(20);
        poller.pollOnce();
        String second = names(d.in()).get(0);
        assertThat(second).startsWith("x.csv.claim-").isNotEqualTo(first);
        assertThat(claimTime(second)).isGreaterThan(claimTime(first));
    }

    private static long claimTime(String claimName) {
        return Long.parseLong(claimName.substring(claimName.lastIndexOf('-') + 1));
    }

    @Test
    void aPendingCompletionWhoseClaimWasTakenOverIsDroppedWithoutEndlessErrors() {
        Dirs d = dirs();
        upload(d.in() + "/x.csv", "x");
        SftpInboundPoller poller =
                poller(settings(d).processedDirectory("/forbidden/archive").build());
        poller.pollOnce();
        assertThat(instances("order-file")).isEqualTo(1);
        long failures = poller.failedCount();
        // another poller took the claim over and processed the file: the claim is gone
        try (SftpSession s = server.open()) {
            s.delete(d.in() + "/" + names(d.in()).get(0), false, false);
        }
        assertThat(poller.pollOnce()).isZero();
        assertThat(poller.pollOnce()).isZero();
        // the entry resolved at once: no failed completion is counted or logged again
        assertThat(poller.failedCount()).isEqualTo(failures);
        assertThat(instances("order-file")).isEqualTo(1);
    }

    @Test
    void twoPollersOnTheSameDirectoryDispatchEveryFileOnce() throws Exception {
        Dirs d = dirs();
        int files = 12;
        for (int i = 0; i < files; i++) {
            upload(d.in() + "/f" + i + ".csv", "x");
        }
        SftpInboundPoller first = poller(settings(d).build());
        SftpInboundPoller second = poller(settings(d).build());
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.Future<Integer> a = pool.submit(() -> {
                go.await();
                return first.pollOnce();
            });
            java.util.concurrent.Future<Integer> b = pool.submit(() -> {
                go.await();
                return second.pollOnce();
            });
            go.countDown();
            int routed =
                    a.get(60, java.util.concurrent.TimeUnit.SECONDS) + b.get(60, java.util.concurrent.TimeUnit.SECONDS);

            assertThat(routed).isEqualTo(files);
            assertThat(instances("order-file")).isEqualTo(files);
            assertThat(names(d.in())).isEmpty();
            assertThat(names(d.archive())).hasSize(files);
            assertThat(first.failedCount() + second.failedCount()).isZero();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void correlatesAMessageToARunningProcessByBusinessKey() {
        Dirs d = dirs();
        runtime().startProcessInstanceByKey("order-waiting", "upd-1");
        upload(d.in() + "/upd-1", "payload");
        SftpInboundPoller poller = poller(settings(d)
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
        SftpInboundPoller poller = poller(settings(d)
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
        SftpInboundPoller poller = poller(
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
        SftpInboundPoller poller = new SftpInboundPoller(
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
        SftpInboundPoller poller = poller(settings(d)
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
        SftpInboundPoller poller = poller(settings(d).batchSize(2).build());
        assertThat(poller.pollOnce()).isEqualTo(2);
        assertThat(names(d.in())).hasSize(3);
        assertThat(poller.pollOnce()).isEqualTo(2);
        assertThat(poller.pollOnce()).isEqualTo(1);
    }

    @Test
    void theScheduledPollerPicksUpFilesUntilItIsClosed() {
        Dirs d = dirs();
        SftpInboundPoller poller = poller(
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
        SftpServerConfig config = SftpContainerSupport.demo();
        config.setPort(1);
        try (SftpServer down = new SftpServer("down", config)) {
            SftpInboundPoller poller = new SftpInboundPoller(down, settings(d).build(), runtime());
            org.assertj.core.api.Assertions.assertThatThrownBy(poller::pollOnce)
                    .hasMessageContaining("Cannot connect to SFTP server 'down'");
        }
    }

    @Test
    void invalidSettingsAreRefused() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> SftpInboundSettings.builder("x").build())
                .hasMessageContaining("'directory' is required");
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> SftpInboundSettings.builder("x").directory("/in").build())
                .hasMessageContaining("processDefinitionKey");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> SftpInboundSettings.builder("x")
                        .directory("/in")
                        .processDefinitionKey("p")
                        .build())
                .hasMessageContaining("MOVE needs 'processedDirectory'");
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> settings(dirs()).businessKeyPattern("nogroup").build())
                .hasMessageContaining("capturing group");
    }
}
