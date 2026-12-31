/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.connect.ConnectorRequestException;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/** The connector on an engine without the plugin uses the default settings, which allow no download. */
class NoPluginEngineTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .closeEngineAfterAllTests()
            .configurator(configuration -> configuration.setProcessEnginePlugins(
                    new java.util.ArrayList<>(List.of(new ConnectProcessEnginePlugin()))))
            .build();

    @Test
    @Deployment(resources = "bpmn/fetch-async.bpmn")
    void downloadsAreSwitchedOff() {
        String processInstanceId = engine.getRuntimeService()
                .startProcessInstanceByKey("fetch-async", Map.of("feedUrl", "https://feeds.example.org/feed.xml"))
                .getId();
        String jobId = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(processInstanceId)
                .singleResult()
                .getId();

        assertThatThrownBy(() -> engine.getManagementService().executeJob(jobId))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessage(
                        "Connector 'rss-fetch' failed: Downloads are switched off: configure allowedHosts (allowed-hosts) with the hosts the connector may call");
    }
}
