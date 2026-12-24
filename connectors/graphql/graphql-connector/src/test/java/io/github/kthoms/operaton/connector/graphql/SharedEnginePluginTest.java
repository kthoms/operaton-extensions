/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.container.impl.metadata.PropertyHelper;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;

/**
 * The shared-engine installation the README documents: {@code bpm-platform.xml} can set only text,
 * number and boolean plugin properties, so the endpoints come from a subclass that the container
 * instantiates by its class name, with no properties.
 */
class SharedEnginePluginTest extends AbstractEngineTest {

    /**
     * The subclass a shared engine registers in {@code bpm-platform.xml}: the README's {@code
     * EnvGraphqlPlugin} reads the URL and the token from environment variables; the test cannot set
     * those, so it builds the same endpoint from the test server's port.
     */
    public static class ShopGraphqlPlugin extends GraphqlPlugin {
        public ShopGraphqlPlugin() {
            setEndpoints(Map.of("shop", TestEndpoints.shop()));
        }
    }

    @Test
    void bpmPlatformXmlCannotSetTheEndpointsProperty() {
        assertThatThrownBy(() -> PropertyHelper.applyProperties(new GraphqlPlugin(), Map.of("endpoints", "shop")))
                .isInstanceOf(ProcessEngineException.class);
    }

    @Test
    void aSubclassRegisteredByClassNameWithNoPropertiesServesTheEngine() throws Exception {
        WIREMOCK.stubFor(post(urlEqualTo("/graphql"))
                .willReturn(aResponse().withStatus(200).withBody("{\"data\":{\"ping\":\"pong\"}}")));
        // what the container does with <plugin><class>...</class></plugin>
        ProcessEnginePlugin plugin = (ProcessEnginePlugin) Class.forName(ShopGraphqlPlugin.class.getName())
                .getDeclaredConstructor()
                .newInstance();
        PropertyHelper.applyProperties(plugin, Map.of());

        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                        .setProcessEngineName("graphql-shared-engine")
                        .setJdbcUrl("jdbc:h2:mem:graphql-shared-engine;DB_CLOSE_DELAY=-1")
                        .setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(plugin);
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            Map<String, Object> result = configuration
                    .getCommandExecutorTxRequired()
                    .execute(context -> GraphqlRegistry.current()
                            .execute(Map.of("query", "query { ping }", "resultPointer", "/ping"), true));

            assertThat(result).containsEntry("status", 200).containsEntry("result", "pong");
            WIREMOCK.verify(postRequestedFor(urlEqualTo("/graphql"))
                    .withHeader("Authorization", equalTo("Bearer " + TestEndpoints.TOKEN)));
        } finally {
            engine.close();
            ((GraphqlPlugin) plugin).close();
        }
    }
}
