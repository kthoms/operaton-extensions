/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.webdav.WebdavConnectorException;
import io.github.kthoms.operaton.connector.webdav.WebdavContainerSupport;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.Entry;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.EntryType;
import io.github.kthoms.operaton.connector.webdav.WebdavServer;
import io.github.kthoms.operaton.connector.webdav.WebdavServerConfig;
import io.github.kthoms.operaton.connector.webdav.WebdavServerRegistry;
import io.github.kthoms.operaton.connector.webdav.WebdavSession;
import io.github.kthoms.operaton.connector.webdav.WebdavSession.ListOptions;
import io.github.kthoms.operaton.connector.webdav.inbound.WebdavInboundSettings.Completion;
import io.github.kthoms.operaton.connector.webdav.inbound.WebdavInboundSettings.Content;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.value.FileValue;

/** The inbound poller against a real Apache httpd with mod_dav and an embedded engine. */
@Deployment(resources = "bpmn/inbound-processes.bpmn")
class WebdavInboundPollerTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    static WebdavServerRegistry registry;
    static WebdavServer arrange;

    @BeforeAll
    static void connect() {
        WebdavContainerSupport.ensureStarted();
        WebdavServerConfig config = WebdavContainerSupport.demo();
        config.setMaxDownloadBytes(1024 * 1024);
        registry = new WebdavServerRegistry(Map.of("demo", config), "demo");
        arrange = new WebdavServer("arrange", WebdavContainerSupport.demo());
    }

    @AfterAll
    static void close() {
        registry.close();
        arrange.close();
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

    private static WebdavInboundSettings.Builder settings(Dirs d) {
        return WebdavInboundSettings.builder("test")
                .directory(d.in())
                .stablePolls(1)
                .completion(Completion.MOVE)
                .processedDirectory(d.archive())
                .failedDirectory(d.failed())
                .processDefinitionKey("order-file");
    }

    private static WebdavInboundPoller poller(WebdavInboundSettings settings) {
        return new WebdavInboundPoller(registry, "demo", settings, runtime());
    }

    private static void upload(String path, String content) {
        arrange.open().put(path, content.getBytes(StandardCharsets.UTF_8), true, true);
    }

    private static List<String> names(String dir) {
        WebdavSession s = arrange.open();
        if (!s.exists(dir)) {
            return List.of();
        }
        return s.list(dir, new ListOptions(e -> true, 1, EnumSet.of(EntryType.FILE), 100)).entries().stream()
                .map(Entry::name)
                .sorted()
                .toList();
    }

    private static long instances(String key) {
        return runtime().createProcessInstanceQuery().processDefinitionKey(key).count();
    }

    @Test
    void startsAProcessWithTheFileAndMovesItAfterwards() throws Exception {
        Dirs d = dirs();
        upload(d.in() + "/order-1001.csv", "id;qty\n1;2\n");
        WebdavInboundPoller poller = poller(settings(d)
                .glob("order-*.csv")
                .businessKeyPattern("order-(\\d+)\\.csv")
                .build());

        assertThat(poller.pollOnce()).isEqualTo(1);

        ProcessInstance instance = runtime()
                .createProcessInstanceQuery()
                .processDefinitionKey("order-file")
                .singleResult();
        assertThat(instance.getBusinessKey()).isEqualTo("1001");
        assertThat(runtime().getVariable(instance.getId(), "webdavFileName")).isEqualTo("order-1001.csv");
        assertThat(runtime().getVariable(instance.getId(), "webdavPath")).isEqualTo(d.in() + "/order-1001.csv");
        assertThat(runtime().getVariable(instance.getId(), "webdavDirectory")).isEqualTo(d.in());
        assertThat(runtime().getVariable(instance.getId(), "webdavSize")).isEqualTo(11L);
        assertThat(runtime().getVariable(instance.getId(), "webdavServer")).isEqualTo("demo");
        assertThat(runtime().getVariable(instance.getId(), "webdavETag")).isNotNull();
        FileValue file = runtime().getVariableTyped(instance.getId(), "webdavFile");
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
    void theFileStaysUntilTheEngineCallSucceedsAndIsQuarantinedAfterMaxAttempts() {
        Dirs d = dirs();
        upload(d.in() + "/a.csv", "x");
        WebdavInboundPoller poller = poller(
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
        WebdavInboundPoller poller = poller(settings(d)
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
        WebdavInboundPoller poller = poller(settings(d).stablePolls(2).build());

        assertThat(poller.pollOnce()).isZero(); // first sight
        upload(d.in() + "/feed.csv", "1234567890-more-data-arrived");
        assertThat(poller.pollOnce()).isZero(); // size changed: stability restarts
        assertThat(instances("order-file")).isZero();
        assertThat(names(d.in())).containsExactly("feed.csv");
        assertThat(poller.pollOnce()).isEqualTo(1); // unchanged between two polls
        assertThat(names(d.archive())).containsExactly("feed.csv");
        ProcessInstance instance = runtime().createProcessInstanceQuery().singleResult();
        assertThat(runtime().getVariable(instance.getId(), "webdavSize")).isEqualTo(28L);
    }

    @Test
    void temporaryMarkedAndNonMatchingFilesAreIgnored() {
        Dirs d = dirs();
        upload(d.in() + "/a.csv.part", "x");
        upload(d.in() + "/b.csv.processed", "x");
        upload(d.in() + "/c.csv.failed", "x");
        upload(d.in() + "/readme.txt", "x");
        WebdavInboundPoller poller =
                poller(settings(d).glob("*.csv*").regex(".*\\.csv").build());

        assertThat(poller.pollOnce()).isZero();
        assertThat(poller.failedCount()).isZero();
        assertThat(names(d.in())).hasSize(4);
    }

    @Test
    void aFileNameThatDoesNotMatchTheBusinessKeyPatternFails() {
        Dirs d = dirs();
        upload(d.in() + "/other.csv", "x");
        WebdavInboundPoller poller =
                poller(settings(d).businessKeyPattern("order-(\\d+)").build());

        assertThat(poller.pollOnce()).isZero();
        assertThat(poller.failedCount()).isEqualTo(1);
        assertThat(names(d.in())).containsExactly("other.csv");
    }

    @Test
    void metadataOnlyDoesNotLoadTheFile() {
        Dirs d = dirs();
        upload(d.in() + "/m.csv", "abc");
        WebdavInboundPoller poller =
                poller(settings(d).content(Content.METADATA).build());

        assertThat(poller.pollOnce()).isEqualTo(1);

        ProcessInstance instance = runtime().createProcessInstanceQuery().singleResult();
        assertThat(runtime().getVariable(instance.getId(), "webdavFile")).isNull();
        assertThat(runtime().getVariable(instance.getId(), "webdavSize")).isEqualTo(3L);
        assertThat(runtime().getVariable(instance.getId(), "webdavModifiedTime"))
                .isNotNull();
        assertThat(instance.getBusinessKey()).isEqualTo("m.csv");
    }

    @Test
    void aFileAtTheSizeLimitIsLoadedAndOneByteOverIsNeitherLoadedNorMoved() {
        Dirs d = dirs();
        upload(d.in() + "/ok.csv", "01234");
        upload(d.in() + "/big.csv", "012345");
        WebdavInboundPoller poller = poller(settings(d).maxFileSize(5L).build());

        assertThat(poller.pollOnce()).isEqualTo(1);

        assertThat(poller.failedCount()).isEqualTo(1);
        assertThat(names(d.in())).containsExactly("big.csv");
        assertThat(names(d.archive())).containsExactly("ok.csv");
        assertThat(instances("order-file")).isEqualTo(1);
    }

    @Test
    void deleteAndMarkCompletion() {
        Dirs d = dirs();
        upload(d.in() + "/del.csv", "x");
        assertThat(poller(settings(d).completion(Completion.DELETE).build()).pollOnce())
                .isEqualTo(1);
        assertThat(names(d.in())).isEmpty();

        upload(d.in() + "/mark.csv", "x");
        WebdavInboundPoller marker =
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

        assertThat(names(d.archive())).hasSize(2).contains("same.csv");
        assertThat(WebdavContainerSupport.read(d.archive() + "/same.csv")).isEqualTo("old");
    }

    @Test
    void aFailedCompletionDoesNotStartTheProcessAgainAndItsCompletionIsRetried() {
        Dirs d = dirs();
        upload(d.in() + "/x.csv", "x");
        // a file where the processed directory should be: the directory cannot be created
        upload(d.root() + "/blocked", "i am a file");
        WebdavInboundPoller poller = poller(
                settings(d).processedDirectory(d.root() + "/blocked/archive").build());

        assertThat(poller.pollOnce()).isZero();
        assertThat(poller.pollOnce()).isZero();
        assertThat(poller.pollOnce()).isZero();

        assertThat(instances("order-file")).as("the process is started once").isEqualTo(1);
        assertThat(poller.failedCount()).isEqualTo(3);
        assertThat(names(d.in())).containsExactly("x.csv");
    }

    @Test
    void aPendingCompletionWhoseFileWasRemovedIsDroppedWithoutEndlessErrors() {
        Dirs d = dirs();
        upload(d.in() + "/x.csv", "x");
        upload(d.root() + "/blocked", "i am a file");
        WebdavInboundPoller poller = poller(
                settings(d).processedDirectory(d.root() + "/blocked/archive").build());
        poller.pollOnce();
        long failures = poller.failedCount();
        arrange.open().delete(d.in() + "/x.csv", false, false);

        // the retry finds the file gone: logged as a warning, counted as processed, never started again
        poller.pollOnce();
        poller.pollOnce();

        assertThat(failures).isEqualTo(1);
        assertThat(poller.failedCount())
                .as("no failed completion is counted again")
                .isEqualTo(1);
        assertThat(poller.processedCount())
                .as("the vanished file counts as completed once")
                .isEqualTo(1);
        assertThat(instances("order-file")).isEqualTo(1);
    }

    @Test
    void markedProcessedAndPartialFilesDoNotCrowdNewFilesOutOfAFullListing() {
        Dirs d = dirs();
        WebdavServerConfig config = WebdavContainerSupport.demo();
        config.setMaxListEntries(3);
        try (WebdavServerRegistry small = new WebdavServerRegistry(Map.of("small", config), "small")) {
            WebdavInboundSettings settings = settings(d).build();
            // files the poller ignores sort before the one it must pick up, and there are more of them than the
            // server's max-list-entries
            for (int i = 0; i < 4; i++) {
                upload(d.in() + "/a" + i + ".csv" + settings.markSuffix(), "x");
            }
            upload(d.in() + "/a4.csv.part", "x");
            upload(d.in() + "/z.csv", "x");
            WebdavInboundPoller poller = new WebdavInboundPoller(small, "small", settings, runtime());

            assertThat(poller.pollOnce()).isEqualTo(1);

            assertThat(instances("order-file")).isEqualTo(1);
            assertThat(names(d.archive())).containsExactly("z.csv");
        }
    }

    @Test
    void correlatesAMessageToARunningProcessByBusinessKey() {
        Dirs d = dirs();
        runtime().startProcessInstanceByKey("order-waiting", "upd-1");
        upload(d.in() + "/upd-1", "payload");
        WebdavInboundPoller poller = poller(settings(d)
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
        WebdavInboundPoller poller = poller(settings(d)
                .processDefinitionKey(null)
                .messageName("file-arrived")
                .build());

        // far more polls than max-attempts (3): a file nobody waits for is not quarantined, it waits
        for (int i = 0; i < 5; i++) {
            assertThat(poller.pollOnce()).isZero();
        }

        assertThat(poller.failedCount())
                .as("a missing waiter is not a failure of the file")
                .isZero();
        assertThat(instances("order-message-start")).isZero();
        assertThat(names(d.in())).containsExactly("new.csv");
        assertThat(names(d.failed())).isEmpty();
    }

    @Test
    void withAStartAndACatchEventOfTheSameMessageOnlyTheCatchEventIsReached() {
        Dirs d = dirs();
        runtime().startProcessInstanceByKey("both-waiting", "b1");
        upload(d.in() + "/b1", "x");
        upload(d.in() + "/b2", "x");
        WebdavInboundPoller poller = poller(
                settings(d).processDefinitionKey(null).messageName("file-both").build());

        assertThat(poller.pollOnce()).isEqualTo(1);

        // b1 continued the waiting instance; b2 had none and failed instead of starting one via the start event
        assertThat(instances("both-waiting")).isZero();
        assertThat(instances("both-by-message")).isZero();
        assertThat(names(d.archive())).containsExactly("b1");
        assertThat(names(d.in())).containsExactly("b2");
    }

    @Test
    void withAKeyAndAMessageARunningInstanceIsContinuedAndAnyOtherFileStartsOne() {
        Dirs d = dirs();
        runtime().startProcessInstanceByKey("both-waiting", "k1");
        upload(d.in() + "/k1", "x");
        WebdavInboundPoller poller = poller(settings(d)
                .processDefinitionKey("both-waiting")
                .messageName("file-both")
                .build());

        assertThat(poller.pollOnce()).isEqualTo(1);
        assertThat(instances("both-waiting")).isZero();

        upload(d.in() + "/k2", "x");
        assertThat(poller.pollOnce()).isEqualTo(1);
        assertThat(instances("both-waiting")).as("k2 started a new instance").isEqualTo(1);
    }

    @Test
    void aPollerOnAnUnknownServerOrWithBrokenSettingsRefusesToBeBuilt() {
        Dirs d = dirs();

        assertThatThrownBy(() ->
                        new WebdavInboundPoller(registry, "nope", settings(d).build(), runtime()))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("Unknown WebDAV server");
        assertThatThrownBy(() -> settings(d).stablePolls(0).build()).hasMessageContaining("'stablePolls'");
        assertThatThrownBy(() -> settings(d).maxAttempts(0).build()).hasMessageContaining("'maxAttempts'");
        assertThatThrownBy(() -> settings(d).batchSize(0).build()).hasMessageContaining("'batchSize'");
        assertThatThrownBy(() -> settings(d).processedDirectory(d.in()).build())
                .hasMessageContaining("'processedDirectory' must not be the watched 'directory' or a directory above")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain(d.in()));
        assertThatThrownBy(() -> settings(d).processedDirectory("/").build())
                .hasMessageContaining("'processedDirectory' must not be the watched");
        assertThatThrownBy(() -> settings(d).failedDirectory(d.in() + "/").build())
                .hasMessageContaining("'failedDirectory' must not be the watched");
        assertThatThrownBy(() -> settings(d).failedDirectory("/").build())
                .hasMessageContaining("'failedDirectory' must not be the watched");
        assertThatThrownBy(
                        () -> settings(d).ignoreSuffixes(List.of(".part", "")).build())
                .hasMessageContaining("'ignoreSuffixes' must not contain a blank entry");
        assertThatThrownBy(() -> settings(d).ignoreSuffixes(List.of(" ")).build())
                .hasMessageContaining("'ignoreSuffixes'");
        assertThatCode(() -> settings(d).processedDirectory(d.in() + "/done").build())
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> settings(d).depth(0).build()).hasMessageContaining("'depth'");
        assertThatThrownBy(() -> settings(d).depth(33).build()).hasMessageContaining("'depth'");
        assertThatThrownBy(() -> settings(d).processDefinitionKey(null).build())
                .hasMessageContaining("set 'processDefinitionKey' or 'messageName'");
        assertThatThrownBy(() -> settings(d).processedDirectory(null).build())
                .hasMessageContaining("completion MOVE needs 'processedDirectory'");
        assertThatThrownBy(() -> settings(d).directory("/a/../b").build())
                .hasMessageContaining("parameter 'directory'");
        assertThatThrownBy(() -> settings(d).businessKeyPattern("no-group").build())
                .hasMessageContaining("capturing group");
        assertThatThrownBy(() -> settings(d).maxFileSize(0L).build()).hasMessageContaining("'maxFileSize'");
        assertThatThrownBy(() -> settings(d).markSuffix(".failed").build()).hasMessageContaining("must differ");
        assertThatThrownBy(() -> settings(d).variablePrefix("1bad").build()).hasMessageContaining("'variablePrefix'");
    }

    @Test
    void theScheduledPollerStartsProcessesOnItsOwnAndStopsOnClose() {
        Dirs d = dirs();
        upload(d.in() + "/auto.csv", "x");
        WebdavInboundPoller poller =
                poller(settings(d).pollInterval(Duration.ofMillis(200)).build());
        poller.start();
        try {
            assertThat(poller.isRunning()).isTrue();

            await().atMost(Duration.ofSeconds(20))
                    .untilAsserted(() -> assertThat(names(d.archive())).containsExactly("auto.csv"));
        } finally {
            poller.close();
        }
        assertThat(poller.isRunning()).isFalse();
        assertThat(instances("order-file")).isEqualTo(1);
    }

    @Test
    void anUnreachableServerFailsThePollLoudly() {
        WebdavServerConfig config = WebdavContainerSupport.demo();
        config.setBaseUrl("http://127.0.0.1:1/dav/");
        config.setConnectTimeout(Duration.ofSeconds(2));
        config.setRequestTimeout(Duration.ofSeconds(3));
        try (WebdavServerRegistry down = new WebdavServerRegistry(Map.of("down", config), "down")) {
            WebdavInboundPoller poller =
                    new WebdavInboundPoller(down, "down", settings(dirs()).build(), runtime());

            assertThatThrownBy(poller::pollOnce).isInstanceOf(WebdavConnectorException.class);
        }
    }

    @Test
    void aFileReplacedAfterItWasHandledIsLeftInPlaceAndHandledAsANewFile() {
        Dirs d = dirs();
        upload(d.in() + "/doc.csv", "first version");
        upload(d.root() + "/blocked", "i am a file");
        // the completion cannot move the file (a file blocks the processed directory), so it stays pending
        WebdavInboundPoller poller = poller(
                settings(d).processedDirectory(d.root() + "/blocked/archive").build());
        assertThat(poller.pollOnce()).isZero();
        assertThat(instances("order-file")).isEqualTo(1);

        // another writer replaces the file, and the obstacle disappears
        upload(d.in() + "/doc.csv", "second version, longer");
        arrange.open().delete(d.root() + "/blocked", false, false);
        long failures = poller.failedCount();

        // the retried completion finds another file than the one it handled and leaves it alone (it would have
        // been moved unseen otherwise); the same poll then handles it as the new file it is
        assertThat(poller.pollOnce()).as("one retried completion, one new file").isEqualTo(2);

        assertThat(poller.failedCount()).isEqualTo(failures);
        assertThat(instances("order-file")).as("a process per version").isEqualTo(2);
        assertThat(names(d.in())).isEmpty();
        String archive = d.root() + "/blocked/archive";
        assertThat(names(archive)).containsExactly("doc.csv");
        assertThat(WebdavContainerSupport.read(archive + "/doc.csv")).isEqualTo("second version, longer");
    }

    @Test
    void aDepthAboveTheServersMaxListDepthIsRefusedAndTheLimitItselfIsAccepted() {
        Dirs d = dirs();
        int limit = registry.server("demo").config().getMaxListDepth();

        assertThatCode(() -> poller(settings(d).depth(limit).build())).doesNotThrowAnyException();
        assertThatThrownBy(() -> poller(settings(d).depth(limit + 1).build()))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessage("Invalid inbound WebDAV settings 'test': 'depth' must be at most max-list-depth (" + limit
                        + ") of server 'demo'");
    }

    @Test
    void aFileForAWaitingInstanceThatStartsLaterIsCorrelatedWhenTheInstanceWaits() {
        Dirs d = dirs();
        upload(d.in() + "/late-1", "payload");
        WebdavInboundPoller poller = poller(settings(d)
                .processDefinitionKey(null)
                .messageName("file-update")
                .build());
        for (int i = 0; i < 4; i++) {
            assertThat(poller.pollOnce()).isZero();
        }
        assertThat(names(d.in())).containsExactly("late-1");
        assertThat(names(d.failed())).isEmpty();

        runtime().startProcessInstanceByKey("order-waiting", "late-1");

        assertThat(poller.pollOnce()).isEqualTo(1);
        assertThat(instances("order-waiting")).isZero();
        assertThat(names(d.archive())).containsExactly("late-1");
    }

    @Test
    void overlappingPollsOfOnePollerHandleEveryFileExactlyOnce() throws Exception {
        Dirs d = dirs();
        int files = 12;
        for (int i = 0; i < files; i++) {
            upload(d.in() + "/f" + i + ".csv", "x");
        }
        WebdavInboundPoller poller =
                poller(settings(d).pollInterval(Duration.ofMillis(20)).build());
        ExecutorService pool = Executors.newFixedThreadPool(3);
        poller.start(); // the scheduled poll runs while the manual ones do
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Integer>> manual = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                manual.add(pool.submit(() -> {
                    go.await();
                    int routed = 0;
                    for (int j = 0; j < 4; j++) {
                        routed += poller.pollOnce();
                    }
                    return routed;
                }));
            }
            go.countDown();
            for (Future<Integer> f : manual) {
                f.get(60, TimeUnit.SECONDS);
            }
            await().atMost(Duration.ofSeconds(30))
                    .untilAsserted(() -> assertThat(names(d.archive())).hasSize(files));
        } finally {
            poller.close();
            pool.shutdownNow();
        }

        assertThat(instances("order-file")).as("one process per file").isEqualTo(files);
        assertThat(names(d.in())).isEmpty();
        assertThat(poller.processedCount()).isEqualTo(files);
        assertThat(poller.failedCount()).isZero();
    }
}
