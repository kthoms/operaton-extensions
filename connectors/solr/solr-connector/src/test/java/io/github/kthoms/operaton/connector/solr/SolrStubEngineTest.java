/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * Runs BPMN in an embedded engine against a local stub that answers in Solr's javabin format: a Solr that misbehaves
 * on purpose (partial results) and the proof that a refused task never reached Solr. No Docker needed.
 */
class SolrStubEngineTest {

    private static final List<String> REQUESTS = new CopyOnWriteArrayList<>();
    private static final HttpServer SERVER = start();
    static SolrPlugin plugin;

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .closeEngineAfterAllTests()
            .configurator(configuration -> {
                SolrConnectionProperties stub = new SolrConnectionProperties();
                stub.setBaseUrl("http://127.0.0.1:" + SERVER.getAddress().getPort() + "/solr");
                stub.setCollection("documents");
                plugin = new SolrPlugin();
                plugin.setConnections(Map.of("default", stub));
                configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
                configuration.getProcessEnginePlugins().add(new SpinProcessEnginePlugin());
                configuration.getProcessEnginePlugins().add(plugin);
            })
            .build();

    private static HttpServer start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                REQUESTS.add(exchange.getRequestMethod() + " "
                        + exchange.getRequestURI().getPath());
                boolean partial = exchange.getRequestURI().getPath().contains("/partial/");
                FakeSolr.sendJavabin(
                        exchange,
                        FakeSolr.queryAnswer(
                                List.of(Map.of("id", "1")), partial ? Map.of("partialResults", true) : Map.of()));
            });
            server.setExecutor(Executors.newCachedThreadPool());
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @AfterAll
    static void close() {
        plugin.close();
        SERVER.stop(0);
    }

    @BeforeEach
    void forget() {
        REQUESTS.clear();
    }

    @Test
    @Deployment(resources = "bpmn/solr-stub.bpmn")
    void partialResultsFailTheTaskWithTheMessageAndNoHitsAreReturned() {
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("partial-results"))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessage("solr-query on collection 'partial' (connection 'default') returned partial results (a"
                        + " shard failed or a time limit was reached); a partial result is never returned");
        assertThat(REQUESTS).containsExactly("POST /solr/partial/select");
        // the instance rolled back: nothing of the partial answer is a variable
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .variableName("hits")
                        .count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/solr-stub.bpmn")
    void aQueryDelegateWithoutAnOutputVariableIsRefusedBeforeSolrIsCalled() {
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("query-without-output"))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessage("solr-query needs at least one output variable field, e.g. 'resultVariable' or"
                        + " 'numFoundVariable'");
        assertThat(REQUESTS).isEmpty();
    }
}
