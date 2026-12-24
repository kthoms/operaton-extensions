/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp.inbound;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.ftp.FtpServer;
import io.github.kthoms.operaton.connector.ftp.FtpTestServer;
import io.github.kthoms.operaton.connector.ftp.FtpTestServer.Reaction;
import io.github.kthoms.operaton.connector.ftp.inbound.FtpInboundSettings.Completion;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * A connection that breaks in the middle of a poll is replaced, so the claim of the file that failed is released
 * at once instead of sitting under its claim name until {@code claim-timeout}.
 */
@Deployment(resources = "bpmn/inbound-processes.bpmn")
class FtpInboundPollerReconnectTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @TempDir
    Path root;

    private static java.util.List<String> names(Path directory) throws Exception {
        try (Stream<Path> files = Files.list(directory)) {
            return files.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }

    @Test
    void aDroppedConnectionDuringTheDownloadStillReleasesTheClaimAndTheNextPollSucceeds() throws Exception {
        try (FtpTestServer ftp = FtpTestServer.plain(root);
                FtpServer server = new FtpServer("demo", ftp.config())) {
            Files.writeString(root.resolve("in/a.csv"), "id;qty\n1;2\n");
            AtomicInteger downloads = new AtomicInteger();
            // the first download kills the control connection, as a firewall that resets idle or long connections does
            ftp.intercept((command, argument) ->
                    command.equals("RETR") && downloads.incrementAndGet() == 1 ? Reaction.DROP : Reaction.PROCEED);
            FtpInboundSettings settings = FtpInboundSettings.builder("reconnect")
                    .directory("/in")
                    .stablePolls(1)
                    .completion(Completion.MOVE)
                    .processedDirectory("/archive")
                    .failedDirectory("/failed")
                    .processDefinitionKey("order-file")
                    .build();
            FtpInboundPoller poller = new FtpInboundPoller(server, settings, engine.getRuntimeService());

            assertThat(poller.pollOnce()).isZero();
            assertThat(poller.failedCount()).isEqualTo(1);
            // the claim was released over a new connection: the file has its own name again
            assertThat(names(root.resolve("in"))).containsExactly("a.csv");
            assertThat(engine.getRuntimeService()
                            .createProcessInstanceQuery()
                            .processDefinitionKey("order-file")
                            .count())
                    .isZero();

            assertThat(poller.pollOnce()).isEqualTo(1);
            assertThat(names(root.resolve("archive"))).containsExactly("a.csv");
            assertThat(names(root.resolve("in"))).isEmpty();
        }
    }
}
