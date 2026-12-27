/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.slf4j.LoggerFactory;

/** Deployment-time class lookup of Fluxnova 7 delegates: a missing class is left to Operaton, a missing type fails. */
class ForeignCallbacksTest {

    /** Serves {@code reference.NeedsMissingType} itself and hides {@code reference.MissingType}. */
    private static final class HidingLoader extends ClassLoader {
        HidingLoader() {
            super(ForeignCallbacksTest.class.getClassLoader());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.equals("reference.MissingType")) {
                throw new ClassNotFoundException(name);
            }
            if (name.equals("reference.NeedsMissingType")) {
                synchronized (getClassLoadingLock(name)) {
                    Class<?> loaded = findLoadedClass(name);
                    if (loaded == null) {
                        try (InputStream in = getParent().getResourceAsStream("reference/NeedsMissingType.class")) {
                            byte[] bytes = in.readAllBytes();
                            loaded = defineClass(name, bytes, 0, bytes.length);
                        } catch (IOException e) {
                            throw new ClassNotFoundException(name, e);
                        }
                    }
                    return loaded;
                }
            }
            return super.loadClass(name, resolve);
        }
    }

    private static ProcessEngine engine(String prefix, ClassLoader loader) {
        StandaloneInMemProcessEngineConfiguration cfg =
                BridgeEngines.configuration(prefix, new FluxnovaBridgePlugin(), Map.of());
        cfg.setClassLoader(loader);
        return cfg.buildProcessEngine();
    }

    private static String process(String key, String className) {
        return BridgeEngines.bpmn("""
                <process id="%s" isExecutable="true">
                  <startEvent id="start"/>
                  <sequenceFlow id="toWork" sourceRef="start" targetRef="work"/>
                  <serviceTask id="work" fluxnova:class="%s"/>
                  <sequenceFlow id="toEnd" sourceRef="work" targetRef="end"/>
                  <endEvent id="end"/>
                </process>
                """.formatted(key, className));
    }

    @Test
    void aClassThatIsNotFoundIsLeftToOperatonAndLoggedAtInfo() {
        Logger logger = (Logger)
                LoggerFactory.getLogger("io.github.kthoms.operaton.plugin.fluxnovabridge.internal.ForeignCallbacks");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        Level before = logger.getLevel();
        logger.setLevel(Level.INFO);
        logger.addAppender(appender);
        ProcessEngine engine = engine("not-found", new HidingLoader());
        try {
            BridgeEngines.deploy(engine, "gone.bpmn", process("gone", "reference.DoesNotExist"));

            assertThat(engine.getRepositoryService()
                            .createProcessDefinitionQuery()
                            .processDefinitionKey("gone")
                            .count())
                    .isEqualTo(1);
        } finally {
            engine.close();
            logger.detachAppender(appender);
            logger.setLevel(before);
        }
        assertThat(appender.list)
                .extracting(ILoggingEvent::getLevel, ILoggingEvent::getFormattedMessage)
                .contains(org.assertj.core.groups.Tuple.tuple(
                        Level.INFO,
                        "Fluxnova 7 bridge: class reference.DoesNotExist of element work cannot be loaded at deployment,"
                                + " left to Operaton: java.lang.ClassNotFoundException: reference.DoesNotExist"));
    }

    @Test
    void aClassTheConfigurationLoaderCannotLinkIsLinkedByTheEngineLoaderLikeOperatonDoes() {
        // ReflectUtil.loadClass tries the next class loader after a LinkageError: so does the bridge
        ProcessEngine engine = engine("linkage", new HidingLoader());
        try {
            BridgeEngines.deploy(engine, "linkage.bpmn", process("linkage", "reference.NeedsMissingType"));

            assertThat(engine.getRepositoryService()
                            .createProcessDefinitionQuery()
                            .processDefinitionKey("linkage")
                            .count())
                    .isEqualTo(1);
        } finally {
            engine.close();
        }
    }
}
