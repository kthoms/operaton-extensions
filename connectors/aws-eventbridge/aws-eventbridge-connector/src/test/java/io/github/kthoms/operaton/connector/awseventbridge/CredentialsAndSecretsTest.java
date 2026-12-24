/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * CFG-12 and SEC-2: a local variable named like a credential or an endpoint is refused by delegates and connectors
 * alike, with a message that names the variable and never its value, and no secret reaches a message or the log.
 */
class CredentialsAndSecretsTest {

    static final AwsEventbridgePlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static Map<String, Object> variables(String credentialName) {
        Map<String, Object> variables = EngineSupport.variables(EngineSupport.putEventsInputs(), Map.of());
        variables.put("source", "s");
        variables.put("detailType", "t");
        variables.put("detail", Map.of("k", "v"));
        variables.put(credentialName, "hunter2-secret-value");
        return variables;
    }

    private static void run(boolean connector, String credentialName) {
        String id = ProcessSupport.id("cred");
        Map<String, String> inputs = new LinkedHashMap<>(EngineSupport.putEventsInputs());
        inputs.put(credentialName, "${" + credentialName + "}");
        ProcessSupport.deploy(
                engine.getProcessEngine(),
                id,
                EngineSupport.model(id, connector, "eventbridge-put-events", inputs, Map.of(), null));
        ProcessSupport.start(engine.getProcessEngine(), id, variables(credentialName));
    }

    @ParameterizedTest
    @ValueSource(strings = {"token", "Password", "SECRET", "url", "accessKey", "secret_key", "endpoint"})
    void aDelegateRefusesALocalVariableNamedLikeACredential(String name) {
        assertThatThrownBy(() -> run(false, name))
                .hasMessageContaining("'" + name + "' is not accepted as an input")
                .hasMessageContaining("credentials and the endpoint are configuration")
                .hasMessageNotContaining("hunter2");
    }

    @ParameterizedTest
    @ValueSource(strings = {"token", "url", "secretKey"})
    void aConnectorRefusesTheSameNames(String name) {
        assertThatThrownBy(() -> run(true, name))
                .hasMessageContaining("'" + name + "' is not accepted as an input")
                .hasMessageNotContaining("hunter2");
    }

    @Test
    void aLocalVariableThatIsNoParameterAndNoCredentialIsLeftAlone() {
        String bus = LocalStackSupport.createBus("others");
        String sink = LocalStackSupport.routeToQueue(bus);
        String id = ProcessSupport.id("other");
        Map<String, String> inputs = new LinkedHashMap<>(EngineSupport.putEventsInputs());
        inputs.put("orderNumber", "${orderNumber}");
        ProcessSupport.deploy(
                engine.getProcessEngine(),
                id,
                EngineSupport.model(id, false, "eventbridge-put-events", inputs, Map.of(), null));
        Map<String, Object> variables = variables("orderNumber");
        variables.put("eventBus", bus);

        ProcessSupport.start(engine.getProcessEngine(), id, variables);

        assertThat(LocalStackSupport.drain(sink, 1)).hasSize(1);
    }

    @Test
    void theSecretOfTheConfigurationIsInNoMessageAndNoLog() {
        AwsEventbridgeConfig config = new AwsEventbridgeConfig();
        config.setAccessKey("AKIA-secret-access-key");
        config.setSecretKey("secret-key-material");
        config.setMaxEntries(0);
        try (LogCapture log = new LogCapture()) {
            assertThatThrownBy(() -> new AwsEventbridgeRegistry(config))
                    .hasMessageNotContaining("secret")
                    .hasMessageNotContaining("AKIA");
            assertThat(log.text()).doesNotContain("secret-key-material").doesNotContain("AKIA-secret");
        }
        assertThat(List.of(config.toString())).noneMatch(text -> text.contains("secret"));
    }
}
