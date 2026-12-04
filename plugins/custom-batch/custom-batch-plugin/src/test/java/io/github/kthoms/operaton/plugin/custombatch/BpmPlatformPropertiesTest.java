/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.custombatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.container.impl.metadata.PropertyHelper;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;

/**
 * What {@code bpm-platform.xml} can configure: the engine applies a plugin's properties with
 * {@link PropertyHelper#applyProperties}, which converts only int, long, float and boolean and passes everything else
 * as a String to a single, non-overloaded setter.
 */
class BpmPlatformPropertiesTest {

    private static final Set<Class<?>> CONVERTIBLE =
            Set.of(String.class, int.class, long.class, float.class, boolean.class);

    /** Settings that are objects and can only be set from code; the README says so. */
    private static final Set<String> CODE_ONLY = Set.of("setHandlers");

    /** A handler that a {@code bpm-platform.xml} can name: public, with a public constructor without arguments. */
    public static class XmlHandler extends CustomBatchJobHandler<Long> {
        public XmlHandler() {
            super("xml-handler", Long.class);
        }

        @Override
        protected void executeItems(List<Long> items, CommandContext commandContext) {}
    }

    @Test
    void everyDocumentedSettingCanBeAppliedLikeTheEngineDoes() {
        CustomBatchPlugin plugin = new CustomBatchPlugin();
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("handlerClassesCsv", XmlHandler.class.getName());
        properties.put("historyTimeToLiveLines", "xml-handler=P30D\n# comment\n");

        PropertyHelper.applyProperties(plugin, properties);

        assertThat(plugin.getHandlers()).singleElement().isInstanceOf(XmlHandler.class);
        assertThat(plugin.getHistoryTimeToLive()).containsExactly(Map.entry("xml-handler", "P30D"));
    }

    @Test
    void aRealBpmPlatformXmlConfiguresThePlugin() throws Exception {
        String xml = """
                <bpm-platform xmlns="http://www.operaton.org/schema/1.0/BpmPlatform">
                  <job-executor><job-acquisition name="default"/></job-executor>
                  <process-engine name="default">
                    <job-acquisition>default</job-acquisition>
                    <plugins><plugin>
                      <class>%s</class>
                      <properties>
                        <property name="handlerClassesCsv">%s</property>
                        <property name="historyTimeToLiveLines">
                          xml-handler=P7D
                        </property>
                      </properties>
                    </plugin></plugins>
                  </process-engine>
                </bpm-platform>
                """.formatted(CustomBatchPlugin.class.getName(), XmlHandler.class.getName());
        CustomBatchPlugin plugin = new CustomBatchPlugin();

        PropertyHelper.applyProperties(plugin, BpmPlatformXmlSupport.pluginProperties(xml));

        assertThat(plugin.getHandlers()).singleElement().isInstanceOf(XmlHandler.class);
        assertThat(plugin.getHistoryTimeToLive()).containsExactly(Map.entry("xml-handler", "P7D"));
    }

    /** Records, outside the class under test (reading a static field of it would initialize it), that it ran. */
    static final class InitProbe {
        static final java.util.concurrent.atomic.AtomicBoolean RAN = new java.util.concurrent.atomic.AtomicBoolean();

        private InitProbe() {}
    }

    /** Not a handler, with a static initializer that must never run just because its name was listed. */
    public static class NotAHandler {
        static {
            InitProbe.RAN.set(true);
        }

        public NotAHandler() {}
    }

    @Test
    void aClassOfTheWrongTypeIsRejectedWithoutInitializingIt() {
        Throwable failure = catchThrowable(() -> PropertyHelper.applyProperties(
                new CustomBatchPlugin(), Map.of("handlerClassesCsv", NotAHandler.class.getName())));

        assertThat(failure).isNotNull();
        assertThat(messages(failure)).contains("does not extend");
        assertThat(InitProbe.RAN).as("static initializer ran").isFalse();
    }

    @Test
    void aHandlerClassThatCannotBeUsedIsRefusedByName() {
        for (String bad : List.of("com.acme.DoesNotExist", String.class.getName(), RecordingHandler.class.getName())) {
            Throwable failure = catchThrowable(
                    () -> PropertyHelper.applyProperties(new CustomBatchPlugin(), Map.of("handlerClassesCsv", bad)));
            assertThat(failure).isNotNull();
            assertThat(messages(failure)).contains(bad.equals(RecordingHandler.class.getName()) ? "constructor" : bad);
        }
    }

    private static String messages(Throwable failure) {
        StringBuilder all = new StringBuilder();
        for (Throwable t = failure; t != null; t = t.getCause()) {
            all.append(t.getMessage()).append('\n');
        }
        return all.toString();
    }

    /** Class guard: a setting of a type the engine cannot convert needs a text setter, or is declared code-only. */
    @Test
    void everySettingOfAnUnconvertibleTypeHasATextSetterOrIsCodeOnly() {
        List<String> missing = new ArrayList<>();
        for (Method setter : CustomBatchPlugin.class.getMethods()) {
            if (!setter.getName().startsWith("set")
                    || setter.getParameterCount() != 1
                    || CONVERTIBLE.contains(setter.getParameterTypes()[0])
                    || CODE_ONLY.contains(setter.getName())) {
                continue;
            }
            boolean hasText = false;
            for (Method other : CustomBatchPlugin.class.getMethods()) {
                if (other.getName().startsWith(setter.getName())
                        && other.getName().length() > setter.getName().length()
                        && other.getParameterCount() == 1
                        && CONVERTIBLE.contains(other.getParameterTypes()[0])) {
                    hasText = true;
                }
            }
            if (!hasText) {
                missing.add(setter.getName());
            }
        }
        assertThat(missing).as("settings bpm-platform.xml cannot reach").isEmpty();
    }

    @Test
    void settersHaveDistinctNamesSoTheEngineFindsASingleSetter() {
        Map<String, Integer> byName = new LinkedHashMap<>();
        for (Method m : CustomBatchPlugin.class.getMethods()) {
            if (m.getName().startsWith("set") && m.getParameterCount() == 1) {
                byName.merge(m.getName(), 1, Integer::sum);
            }
        }
        assertThat(byName)
                .allSatisfy((name, count) -> assertThat(count).as(name).isEqualTo(1));
    }
}
