/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav;

import static io.github.kthoms.operaton.connector.webdav.StubWebdavServer.bareFileEntry;
import static io.github.kthoms.operaton.connector.webdav.StubWebdavServer.collectionEntry;
import static io.github.kthoms.operaton.connector.webdav.StubWebdavServer.fileEntry;
import static io.github.kthoms.operaton.connector.webdav.StubWebdavServer.multistatus;
import static io.github.kthoms.operaton.connector.webdav.StubWebdavServer.respond;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.webdav.inbound.WebdavInboundPoller;
import io.github.kthoms.operaton.connector.webdav.inbound.WebdavInboundSettings;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** The inbound poller against a stub of the real protocol for the answers a real server does not give on request. */
@Deployment(resources = "bpmn/inbound-processes.bpmn")
class WebdavInboundStubTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    private static WebdavInboundSettings.Builder settings() {
        return WebdavInboundSettings.builder("stub")
                .directory("/in")
                .stablePolls(1)
                .completion(WebdavInboundSettings.Completion.DELETE)
                .content(WebdavInboundSettings.Content.METADATA);
    }

    @Test
    void aFileWithAnUnusableNameIsLeftOutOnEveryPollWithoutFailuresAndTheOthersAreHandled() {
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> {
                    String path = exchange.getRequestURI().getPath();
                    if (exchange.getRequestMethod().equals("PROPFIND")) {
                        if (path.equals("/dav/in/")) {
                            multistatus(
                                    exchange,
                                    collectionEntry("/dav/in/")
                                            + fileEntry("/dav/in/ok.csv", 1)
                                            + fileEntry("/dav/in/forged%0Aline.csv", 1)
                                            + fileEntry("/dav/in/a%5Cb.csv", 1));
                        } else {
                            multistatus(exchange, fileEntry(path, 1));
                        }
                    } else {
                        respond(exchange, 204, null, "");
                    }
                });
                WebdavServerRegistry registry = new WebdavServerRegistry(Map.of("stub", stub.config()), "stub")) {
            WebdavInboundPoller poller = new WebdavInboundPoller(
                    registry,
                    "stub",
                    settings().processDefinitionKey("order-file").build(),
                    engine.getRuntimeService());

            assertThat(poller.pollOnce()).isEqualTo(1);
            assertThat(poller.pollOnce()).isEqualTo(1); // the stub still lists ok.csv: handled again, nothing else

            assertThat(poller.failedCount())
                    .as("a name that cannot be addressed is not a failure")
                    .isZero();
            assertThat(engine.getRuntimeService()
                            .createProcessInstanceQuery()
                            .processDefinitionKey("order-file")
                            .count())
                    .isEqualTo(2);
            assertThat(stub.requests())
                    .extracting(StubWebdavServer.Request::path)
                    .noneMatch(p -> p.contains("forged") || p.contains("%5C") || p.contains("a\\b"));
        }
    }

    @Test
    void aCorrelatedInstanceDoesNotKeepTheETagAndTimeOfAnEarlierFile() {
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> {
                    String path = exchange.getRequestURI().getPath();
                    if (exchange.getRequestMethod().equals("PROPFIND")) {
                        if (path.equals("/dav/in/")) {
                            multistatus(exchange, collectionEntry("/dav/in/") + bareFileEntry("/dav/in/upd-1", 1));
                        } else {
                            multistatus(exchange, bareFileEntry(path, 1));
                        }
                    } else {
                        respond(exchange, 204, null, "");
                    }
                });
                WebdavServerRegistry registry = new WebdavServerRegistry(Map.of("stub", stub.config()), "stub")) {
            ProcessInstance instance = engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "order-waiting",
                            "upd-1",
                            Map.of("webdavETag", "\"etag-of-the-first-file\"", "webdavModifiedTime", "2026-01-01"));
            WebdavInboundPoller poller = new WebdavInboundPoller(
                    registry, "stub", settings().messageName("file-update").build(), engine.getRuntimeService());

            assertThat(poller.pollOnce()).isEqualTo(1);

            for (String name : new String[] {"webdavETag", "webdavModifiedTime"}) {
                HistoricVariableInstance variable = engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName(name)
                        .singleResult();
                assertThat(variable).as(name).isNotNull();
                assertThat(variable.getValue()).as(name).isNull();
            }
        }
    }

    @Test
    void filesNobodyWaitsForNeitherUseUpTheBatchNorAreDownloaded() {
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> {
                    String path = exchange.getRequestURI().getPath();
                    switch (exchange.getRequestMethod()) {
                        case "PROPFIND" -> {
                            if (path.equals("/dav/in/")) {
                                multistatus(
                                        exchange,
                                        collectionEntry("/dav/in/")
                                                + fileEntry("/dav/in/a1.csv", 1)
                                                + fileEntry("/dav/in/a2.csv", 1)
                                                + fileEntry("/dav/in/a3.csv", 1)
                                                + fileEntry("/dav/in/z-take.csv", 1));
                            } else {
                                multistatus(exchange, fileEntry(path, 1));
                            }
                        }
                        case "GET" -> respond(exchange, 200, "text/plain", "x");
                        default -> respond(exchange, 204, null, "");
                    }
                });
                WebdavServerRegistry registry = new WebdavServerRegistry(Map.of("stub", stub.config()), "stub")) {
            WebdavInboundPoller poller = new WebdavInboundPoller(
                    registry,
                    "stub",
                    settings()
                            .processDefinitionKey(null)
                            .messageName("file-update")
                            .content(WebdavInboundSettings.Content.FILE)
                            .batchSize(2)
                            .build(),
                    engine.getRuntimeService());
            engine.getRuntimeService().startProcessInstanceByKey("order-waiting", "z-take.csv");

            assertThat(poller.pollOnce())
                    .as("a1 and a2 fill the batch, nobody waits")
                    .isZero();
            assertThat(poller.pollOnce())
                    .as("a1 and a2 are parked, so the batch reaches z-take.csv")
                    .isEqualTo(1);

            assertThat(poller.failedCount()).isZero();
            assertThat(stub.requests())
                    .filteredOn(r -> r.method().equals("GET"))
                    .extracting(StubWebdavServer.Request::path)
                    .containsExactly("/dav/in/z-take.csv");
        }
    }
}
