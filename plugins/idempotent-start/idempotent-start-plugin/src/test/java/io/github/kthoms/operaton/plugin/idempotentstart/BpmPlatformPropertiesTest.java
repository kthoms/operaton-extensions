/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.plugin.idempotentstart;

import static io.github.kthoms.operaton.plugin.idempotentstart.DuplicateStartMode.REJECT;
import static io.github.kthoms.operaton.plugin.idempotentstart.DuplicateStartMode.RETURN_EXISTING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.idempotentstart.Engines.OpenEngine;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.container.impl.metadata.BpmPlatformXmlParse;
import org.operaton.bpm.container.impl.metadata.BpmPlatformXmlParser;
import org.operaton.bpm.container.impl.metadata.PropertyHelper;

/**
 * The shared engine: {@code bpm-platform.xml} is parsed by the engine's own parser and the plugin is configured
 * with {@link PropertyHelper#applyProperties}, as the container does. It converts only int, long, float and boolean
 * and passes everything else as text to a single, non-overloaded setter, so the rules are one text property.
 */
class BpmPlatformPropertiesTest {

    private static final String XML = """
            <bpm-platform xmlns="http://www.operaton.org/schema/1.0/BpmPlatform">
              <job-executor><job-acquisition name="default"/></job-executor>
              <process-engine name="default">
                <job-acquisition>default</job-acquisition>
                <plugins><plugin>
                  <class>io.github.kthoms.operaton.plugin.idempotentstart.IdempotentStartPlugin</class>
                  <properties>
                    <property name="rulesText">order-intake=reject@PT24H, invoice-*=return-existing</property>
                    <property name="createTableEnabled">true</property>
                    <property name="allowUntrackedKeyChanges">false</property>
                  </properties>
                </plugin></plugins>
              </process-engine>
            </bpm-platform>
            """;

    private static Map<String, String> pluginProperties(String xml) {
        BpmPlatformXmlParse parse = new BpmPlatformXmlParser().createParse();
        parse.sourceInputStream(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        parse.execute();
        return parse.getBpmPlatformXml()
                .getProcessEngines()
                .get(0)
                .getPlugins()
                .get(0)
                .getProperties();
    }

    @Test
    void aRealBpmPlatformXmlConfiguresThePluginAndTheEngineGuardsWithIt() {
        IdempotentStartPlugin plugin = new IdempotentStartPlugin();

        PropertyHelper.applyProperties(plugin, pluginProperties(XML));

        assertThat(plugin.getRules())
                .containsExactly(
                        new StartRule("order-intake", REJECT, Duration.ofHours(24)),
                        StartRule.of("invoice-*", RETURN_EXISTING));
        try (OpenEngine open = Engines.open(plugin)) {
            Engines.deploy(open.engine(), Models.waiting("order-intake"), Models.waiting("invoice-1"));
            var runtime = open.engine().getRuntimeService();
            runtime.startProcessInstanceByKey("order-intake", "1");
            assertThatThrownBy(() -> runtime.startProcessInstanceByKey("order-intake", "1"))
                    .isExactlyInstanceOf(DuplicateProcessInstanceException.class);
            String invoice = runtime.startProcessInstanceByKey("invoice-1", "1").getId();
            assertThat(runtime.startProcessInstanceByKey("invoice-1", "1").getId())
                    .isEqualTo(invoice);
        }
    }

    @Test
    void anInvalidRuleTextFailsWhenTheContainerAppliesIt() {
        IdempotentStartPlugin plugin = new IdempotentStartPlugin();

        assertThatThrownBy(() -> PropertyHelper.applyProperties(plugin, Map.of("rulesText", "order-intake=maybe")))
                .hasStackTraceContaining("unknown duplicate start mode 'maybe'");
    }
}
