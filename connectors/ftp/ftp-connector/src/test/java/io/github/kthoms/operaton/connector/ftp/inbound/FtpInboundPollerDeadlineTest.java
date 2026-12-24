/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.kthoms.operaton.connector.ftp.FtpServer;
import io.github.kthoms.operaton.connector.ftp.FtpServerConfig;
import io.github.kthoms.operaton.connector.ftp.FtpTestServer;
import io.github.kthoms.operaton.connector.ftp.TricklingProxy;
import io.github.kthoms.operaton.connector.ftp.inbound.FtpInboundSettings.Completion;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * The poll deadline: a server that trickles a file cuts the poll off without counting against the file, and an engine
 * failure that happens after the deadline passed is still the file's and is counted.
 */
@Deployment(resources = {"bpmn/inbound-processes.bpmn", "bpmn/inbound-slow-failure.bpmn"})
class FtpInboundPollerDeadlineTest {

    private static final Duration CALL = Duration.ofSeconds(3);

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @TempDir
    Path root;

    private static List<String> names(Path directory) throws Exception {
        if (!Files.exists(directory)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(directory)) {
            return files.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }

    private FtpServerConfig config(FtpTestServer ftp) {
        FtpServerConfig config = ftp.config();
        config.setOperationTimeout(Duration.ofSeconds(1));
        config.setCallTimeout(CALL);
        return config;
    }

    private FtpInboundSettings settings(String processKey) {
        return FtpInboundSettings.builder("deadline")
                .directory("/in")
                .stablePolls(1)
                .completion(Completion.MOVE)
                .processedDirectory("/archive")
                .failedDirectory("/failed")
                .maxAttempts(2)
                .claimTimeout(Duration.ofSeconds(1))
                .processDefinitionKey(processKey)
                .build();
    }

    @Test
    void aTricklingFileCutsThePollOffWithoutCountingAgainstItAndTheOtherFileWaitsForTheNextPoll() throws Exception {
        try (FtpTestServer ftp = FtpTestServer.plain(root);
                TricklingProxy proxy = new TricklingProxy(
                        ftp.config().getPort(), line -> line.startsWith("RETR ") && line.contains("a.csv"))) {
            FtpServerConfig config = config(ftp);
            config.setPort(proxy.port());
            FtpServer server = new FtpServer("demo", config);
            // 20 s of trickle at one byte per 200 ms: far more than the call-timeout of 3 s
            Files.writeString(root.resolve("in/a.csv"), "id;qty\n" + "1;2\n".repeat(25));
            Files.writeString(root.resolve("in/b.csv"), "id;qty\n3;4\n");
            FtpInboundPoller poller = new FtpInboundPoller(server, settings("order-file"), engine.getRuntimeService());

            // 1: cut off while a.csv trickles; b.csv is not touched in that poll
            assertCutOff(poller);
            assertThat(names(root.resolve("in"))).as("b.csv untouched").contains("b.csv");
            assertThat(processInstances()).isZero();
            // the claim of a.csv could not be given back over the closed connection: it expires and is taken over
            Thread.sleep(1_200);

            // 2: the poll takes the claim of a.csv over (its listing is from before) and handles b.csv
            assertThat(poller.pollOnce()).isEqualTo(1);
            assertThat(names(root.resolve("archive"))).containsExactly("b.csv");

            // 3: a.csv trickles again and the poll is cut off again: two cut-offs equal max-attempts (2), so were
            // they counted, a.csv would be quarantined by now
            assertCutOff(poller);
            assertThat(names(root.resolve("failed"))).as("never quarantined").isEmpty();
            assertThat(poller.failedCount()).isZero();

            // the server recovers: a.csv is taken over and handled in the poll after
            proxy.enable(false);
            Thread.sleep(1_200);
            poller.pollOnce();
            assertThat(poller.pollOnce()).isEqualTo(1);
            assertThat(names(root.resolve("archive"))).containsExactly("a.csv", "b.csv");
            assertThat(names(root.resolve("in"))).isEmpty();
            assertThat(poller.failedCount()).isZero();
        }
    }

    /** One poll that ends at the call-timeout and routes nothing, without a failure counted against a file. */
    private void assertCutOff(FtpInboundPoller poller) {
        long start = System.nanoTime();
        int routed = assertTimeoutPreemptively(Duration.ofSeconds(15), poller::pollOnce);
        assertThat(routed).isZero();
        assertThat(Duration.ofNanos(System.nanoTime() - start))
                .as("the poll ends at the call-timeout")
                .isBetween(Duration.ofMillis(2500), Duration.ofSeconds(8));
        assertThat(poller.failedCount()).as("a cut-off is not a failure").isZero();
    }

    private long processInstances() {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey("order-file")
                .count();
    }

    @Test
    void anEngineFailureAfterTheDeadlineIsCounted() throws Exception {
        try (FtpTestServer ftp = FtpTestServer.plain(root);
                FtpServer server = new FtpServer("demo", config(ftp))) {
            Files.writeString(root.resolve("in/a.csv"), "id;qty\n1;2\n");
            FtpInboundPoller poller =
                    new FtpInboundPoller(server, settings("slow-failing"), engine.getRuntimeService());

            long start = System.nanoTime();
            assertThat(poller.pollOnce()).isZero();
            assertThat(Duration.ofNanos(System.nanoTime() - start))
                    .as("the engine call outlasted the call-timeout")
                    .isGreaterThanOrEqualTo(CALL);
            assertThat(poller.failedCount())
                    .as("not the deadline's doing: the engine failed, so the attempt counts")
                    .isEqualTo(1);
        }
    }
}
