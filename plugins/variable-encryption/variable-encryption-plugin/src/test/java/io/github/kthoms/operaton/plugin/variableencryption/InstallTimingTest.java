/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.variableencryption;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.jobexecutor.DefaultJobExecutor;
import org.operaton.bpm.engine.impl.variable.serializer.DefaultVariableSerializers;
import org.operaton.bpm.engine.impl.variable.serializer.StringValueSerializer;
import org.operaton.bpm.engine.impl.variable.serializer.TypedValueSerializer;
import org.operaton.bpm.engine.impl.variable.serializer.ValueFields;
import org.operaton.bpm.engine.impl.variable.serializer.VariableSerializerFactory;
import org.operaton.bpm.engine.impl.variable.serializer.VariableSerializers;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.impl.value.UntypedValueImpl;
import org.operaton.bpm.engine.variable.type.ValueType;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * The encryption must be in place before the engine can run a job, and serializers that other
 * plugins add in {@code postInit} must be covered whichever plugin comes first.
 */
class InstallTimingTest {

    static final String MARKER = "$operaton-ve$1$k1";

    final String database = "vt" + UUID.randomUUID().toString().replace("-", "");
    final AtomicInteger counter = new AtomicInteger();
    final List<ProcessEngine> engines = new ArrayList<>();

    @AfterEach
    void tearDown() {
        if (!engines.isEmpty()) {
            new RawRows(((ProcessEngineConfigurationImpl) engines.get(0).getProcessEngineConfiguration())
                            .getDataSource())
                    .update("drop all objects");
        }
        engines.forEach(ProcessEngine::close);
        assertThat(org.operaton.bpm.engine.ProcessEngines.getProcessEngines())
                .as("a test of this class must not leave an engine registered")
                .doesNotContainKey("default");
    }

    private static VariableEncryptionPlugin encryption() {
        VariableEncryptionPlugin plugin = new VariableEncryptionPlugin();
        plugin.setKeys(Map.of("k1", TestKeys.KEY_1));
        plugin.setActiveKeyId("k1");
        plugin.setVariableNames(List.of("iban"));
        return plugin;
    }

    private StandaloneInMemProcessEngineConfiguration configuration(boolean jobExecutor) {
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setProcessEngineName(database + "-" + counter.incrementAndGet());
        cfg.setJdbcUrl("jdbc:h2:mem:" + database + ";DB_CLOSE_DELAY=-1");
        cfg.setDatabaseSchemaUpdate(ProcessEngineConfiguration.DB_SCHEMA_UPDATE_TRUE);
        cfg.setJobExecutorActivate(jobExecutor);
        cfg.setHistory(ProcessEngineConfiguration.HISTORY_FULL);
        return cfg;
    }

    private ProcessEngine build(ProcessEngineConfigurationImpl cfg) {
        ProcessEngine engine = cfg.buildProcessEngine();
        engines.add(engine);
        return engine;
    }

    /** Records which serializer the engine uses for strings at the moment the job executor starts. */
    static final class RecordingJobExecutor extends DefaultJobExecutor {
        final AtomicReference<String> stringSerializerAtStart = new AtomicReference<>();
        final AtomicReference<String> lateSerializerAtStart = new AtomicReference<>();
        ProcessEngineConfigurationImpl configuration;

        @Override
        protected void startExecutingJobs() {
            stringSerializerAtStart.set(configuration
                    .getVariableSerializers()
                    .getSerializerByName("string")
                    .getClass()
                    .getSimpleName());
            TypedValueSerializer<?> late =
                    configuration.getVariableSerializers().getSerializerByName("late-string");
            lateSerializerAtStart.set(late == null ? "absent" : late.getClass().getSimpleName());
            super.startExecutingJobs();
        }
    }

    @Test
    void theEncryptionIsInstalledBeforeTheJobExecutorStarts() {
        StandaloneInMemProcessEngineConfiguration cfg = configuration(true);
        RecordingJobExecutor executor = new RecordingJobExecutor();
        executor.setAutoActivate(true);
        executor.configuration = cfg;
        cfg.setJobExecutor(executor);
        cfg.getProcessEnginePlugins().add(encryption());

        build(cfg);

        assertThat(executor.stringSerializerAtStart.get()).isEqualTo("EncryptingSerializer");
    }

    @Test
    void aDueJobRunningAtEngineStartStoresItsVariableEncrypted() throws Exception {
        StandaloneInMemProcessEngineConfiguration first = configuration(false);
        first.getProcessEnginePlugins().add(encryption());
        ProcessEngine engineOne = build(first);
        engineOne
                .getRepositoryService()
                .createDeployment()
                .addClasspathResource("processes/writer.bpmn20.xml")
                .deploy();
        engineOne.getRuntimeService().startProcessInstanceByKey("writer-process");
        assertThat(engineOne.getManagementService().createJobQuery().count()).isEqualTo(1); // due now
        engineOne.close();
        engines.clear();

        // the job executor of this engine starts while the engine is being built and finds the due job
        StandaloneInMemProcessEngineConfiguration second = configuration(true);
        second.getProcessEnginePlugins().add(encryption());
        ProcessEngine engineTwo = build(second);

        long deadline = System.nanoTime() + 30_000_000_000L;
        while (engineTwo.getManagementService().createJobQuery().count() > 0 && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(engineTwo.getManagementService().createJobQuery().count()).isZero();

        RawRows raw = new RawRows(second.getDataSource()); // the instance has ended: only history is left
        assertThat(raw.historicVariable("iban").get("TEXT_")).isEqualTo(MARKER);
        assertThat(raw.everythingStored()).doesNotContain(WriteIbanDelegate.IBAN);
    }

    /** Adds, in postInit, a serializer of its own name that is chosen for every string. */
    static final class LateSerializerPlugin extends AbstractProcessEnginePlugin {
        @Override
        public void postInit(ProcessEngineConfigurationImpl cfg) {
            cfg.getVariableSerializers()
                    .addSerializer(
                            new StringValueSerializer() {
                                @Override
                                public String getName() {
                                    return "late-string";
                                }
                            },
                            0);
        }
    }

    private void assertLateSerializerIsEncrypted(boolean encryptionFirst) {
        assertLateSerializerIsEncrypted(encryptionFirst, false);
    }

    private void assertLateSerializerIsEncrypted(boolean encryptionFirst, boolean composite) {
        StandaloneInMemProcessEngineConfiguration cfg = configuration(true);
        RecordingJobExecutor executor = new RecordingJobExecutor();
        executor.setAutoActivate(true);
        executor.configuration = cfg;
        cfg.setJobExecutor(executor);
        if (composite) {
            cfg.getProcessEnginePlugins()
                    .add(
                            encryptionFirst
                                    ? new CompositeProcessEnginePlugin(encryption(), new LateSerializerPlugin())
                                    : new CompositeProcessEnginePlugin(new LateSerializerPlugin(), encryption()));
        } else if (encryptionFirst) {
            cfg.getProcessEnginePlugins().add(encryption());
            cfg.getProcessEnginePlugins().add(new LateSerializerPlugin());
        } else {
            cfg.getProcessEnginePlugins().add(new LateSerializerPlugin());
            cfg.getProcessEnginePlugins().add(encryption());
        }
        ProcessEngine engine = build(cfg);
        assertThat(executor.lateSerializerAtStart.get()).isEqualTo("EncryptingSerializer"); // wrapped before any job
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("processes/applicant.bpmn20.xml")
                .deploy();
        String id = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "applicant-process",
                        org.operaton.bpm.engine.variable.Variables.createVariables()
                                .putValue("iban", "DE89370400440532013000")
                                .putValue("note", "visible"))
                .getId();

        RawRows raw = new RawRows(cfg.getDataSource());
        Map<String, Object> row = raw.runtimeVariable("iban");
        assertThat(row.get("TYPE_")).isEqualTo("late-string"); // the late serializer was the one used ...
        assertThat(row.get("TEXT_")).isEqualTo(MARKER); // ... and it encrypted
        assertThat(raw.everythingStored()).doesNotContain("DE89370400440532013000");
        assertThat(engine.getRuntimeService().getVariable(id, "iban")).isEqualTo("DE89370400440532013000");
        assertThat(raw.runtimeVariable("note").get("TEXT_")).isEqualTo("visible"); // not designated: plaintext
    }

    @Test
    void aSerializerAddedInPostInitByAPluginAfterTheEncryptionIsEncrypted() {
        assertLateSerializerIsEncrypted(true);
    }

    @Test
    void aSerializerAddedInPostInitByAPluginBeforeTheEncryptionIsEncrypted() {
        assertLateSerializerIsEncrypted(false);
    }

    @Test
    void aSerializerAddedInPostInitInsideACompositeIsEncryptedInBothOrders() {
        assertLateSerializerIsEncrypted(true, true); // what Spring Boot registers
        engines.forEach(ProcessEngine::close);
        new RawRows(((ProcessEngineConfigurationImpl) engines.get(0).getProcessEngineConfiguration()).getDataSource())
                .update("drop all objects");
        engines.clear();
        assertLateSerializerIsEncrypted(false, true);
    }

    private static AbstractProcessEnginePlugin registryReplacer() {
        return new AbstractProcessEnginePlugin() {
            @Override
            public void postInit(ProcessEngineConfigurationImpl configuration) {
                configuration.setVariableTypes(
                        new DefaultVariableSerializers().addSerializer(new StringValueSerializer()));
            }
        };
    }

    private static AbstractProcessEnginePlugin fallbackSetter() {
        return new AbstractProcessEnginePlugin() {
            @Override
            public void postInit(ProcessEngineConfigurationImpl configuration) {
                configuration.setFallbackSerializerFactory(new VariableSerializerFactory() {
                    @Override
                    public TypedValueSerializer<?> getSerializer(String serializerName) {
                        return null;
                    }

                    @Override
                    public TypedValueSerializer<?> getSerializer(TypedValue value) {
                        return null;
                    }
                });
            }
        };
    }

    @Test
    void aRegistryReplacedInPostInitByAPluginInsideACompositeIsStillCovered() {
        StandaloneInMemProcessEngineConfiguration cfg = configuration(false);
        cfg.getProcessEnginePlugins().add(new CompositeProcessEnginePlugin(encryption(), registryReplacer()));

        build(cfg);

        assertThat(cfg.getVariableSerializers()
                        .getSerializerByName("string")
                        .getClass()
                        .getSimpleName())
                .isEqualTo("EncryptingSerializer");
    }

    @Test
    void aFallbackFactorySetInPostInitByAPluginInsideACompositeIsStillCovered() {
        StandaloneInMemProcessEngineConfiguration cfg = configuration(false);
        cfg.getProcessEnginePlugins().add(new CompositeProcessEnginePlugin(encryption(), fallbackSetter()));

        build(cfg);

        assertThat(cfg.getFallbackSerializerFactory().getClass().getSimpleName())
                .isEqualTo("EncryptingSerializerFactory");
    }

    @Test
    void aRegistryReplacedAfterTheInstallerIsDetectedWhenTheEngineIsBuilt() {
        StandaloneInMemProcessEngineConfiguration cfg = configuration(false);
        cfg.getProcessEnginePlugins().add(encryption());
        ProcessEngine engine = build(cfg);
        cfg.setVariableTypes(new DefaultVariableSerializers());

        assertThatThrownBy(() -> encryptionPluginOf(cfg).postProcessEngineBuild(engine))
                .isInstanceOf(VariableEncryptionException.class)
                .hasMessageContaining("registry was replaced");
    }

    private static VariableEncryptionPlugin encryptionPluginOf(ProcessEngineConfigurationImpl cfg) {
        return (VariableEncryptionPlugin) cfg.getProcessEnginePlugins().stream()
                .filter(VariableEncryptionPlugin.class::isInstance)
                .findFirst()
                .orElseThrow();
    }

    @Test
    void aCustomRegistryImplementationIsRejectedNotCopied() {
        StandaloneInMemProcessEngineConfiguration cfg = configuration(false);
        cfg.setVariableTypes(new DefaultVariableSerializers() {});
        cfg.getProcessEnginePlugins().add(encryption());

        assertThatThrownBy(cfg::buildProcessEngine)
                .isInstanceOf(VariableEncryptionException.class)
                .hasMessageContaining("own serializer registry");
    }

    @Test
    void theRegistryOfAProcessApplicationJoinIsEncryptedToo() {
        StandaloneInMemProcessEngineConfiguration cfg = configuration(false);
        cfg.getProcessEnginePlugins().add(encryption());
        build(cfg);
        VariableSerializers paSerializers = new DefaultVariableSerializers().addSerializer(new StringValueSerializer() {
            @Override
            public String getName() {
                return "pa-string";
            }
        });

        VariableSerializers joined = cfg.getVariableSerializers().join(paSerializers);

        assertThat(joined.getSerializerByName("pa-string").getClass().getSimpleName())
                .isEqualTo("EncryptingSerializer");
        assertThat(joined.getSerializerByName("string").getClass().getSimpleName())
                .isEqualTo("EncryptingSerializer");
        assertThat(joined.getClass().getSimpleName()).isEqualTo("EncryptingVariableSerializers");
    }

    @Test
    void plaintextRowsOfVersion010StayReadableWithThePlaintextReadMigrationSwitch() {
        // 0.1.0 wrote designated variables in plaintext in some paths (process application serializers, jobs at start)
        StandaloneInMemProcessEngineConfiguration plain = configuration(false);
        ProcessEngine before = build(plain);
        before.getRepositoryService()
                .createDeployment()
                .addClasspathResource("processes/applicant.bpmn20.xml")
                .deploy();
        String id = before.getRuntimeService()
                .startProcessInstanceByKey(
                        "applicant-process",
                        org.operaton.bpm.engine.variable.Variables.createVariables()
                                .putValue("iban", "DE-OLD"))
                .getId();
        before.close();
        engines.clear();

        StandaloneInMemProcessEngineConfiguration refusing = configuration(false);
        refusing.getProcessEnginePlugins().add(encryption());
        ProcessEngine strict = build(refusing);
        assertThatThrownBy(() -> strict.getRuntimeService().getVariable(id, "iban"))
                .isInstanceOf(VariableEncryptionException.class)
                .hasMessageContaining("stored in plaintext");
        strict.close();
        engines.clear();

        VariableEncryptionPlugin migrating = encryption();
        migrating.setAllowPlaintextRead(true);
        StandaloneInMemProcessEngineConfiguration lenient = configuration(false);
        lenient.getProcessEnginePlugins().add(migrating);
        ProcessEngine migrated = build(lenient);
        assertThat(migrated.getRuntimeService().getVariable(id, "iban")).isEqualTo("DE-OLD");
        migrated.getRuntimeService()
                .setVariable(id, "iban", migrated.getRuntimeService().getVariable(id, "iban"));
        RawRows raw = new RawRows(lenient.getDataSource());
        assertThat(raw.runtimeVariable("iban").get("TEXT_")).isEqualTo(MARKER);
    }

    /** Adds, in its preInit and therefore after the installer, a plugin whose postInit replaces the registry. */
    static final class LateAppenderPlugin extends AbstractProcessEnginePlugin {
        @Override
        public void preInit(ProcessEngineConfigurationImpl cfg) {
            cfg.getProcessEnginePlugins().add(new AbstractProcessEnginePlugin() {
                @Override
                public void postInit(ProcessEngineConfigurationImpl configuration) {
                    configuration.setVariableTypes(
                            new DefaultVariableSerializers().addSerializer(new StringValueSerializer()));
                }
            });
        }
    }

    @Test
    void aRegistryReplacedAfterTheInstallerFailsTheBuildClosesTheEngineAndNoJobStoresAVariable() throws Exception {
        StandaloneInMemProcessEngineConfiguration first = configuration(false);
        first.getProcessEnginePlugins().add(encryption());
        ProcessEngine engineOne = build(first);
        engineOne
                .getRepositoryService()
                .createDeployment()
                .addClasspathResource("processes/writer.bpmn20.xml")
                .deploy();
        engineOne.getRuntimeService().startProcessInstanceByKey("writer-process"); // a due job
        engineOne.close();
        engines.clear();

        StandaloneInMemProcessEngineConfiguration second = configuration(true);
        DefaultJobExecutor executor = new DefaultJobExecutor();
        executor.setAutoActivate(true);
        second.setJobExecutor(executor);
        second.getProcessEnginePlugins().add(encryption());
        second.getProcessEnginePlugins().add(new LateAppenderPlugin());

        assertThatThrownBy(second::buildProcessEngine)
                .isInstanceOf(VariableEncryptionException.class)
                .hasMessageContaining("registry was replaced");

        // isRegisteredProcessEngine does not initialize ProcessEngines: getProcessEngine(name) would build the
        // plugin-less "default" engine of operaton.cfg.xml and leave it registered for the tests that run after this
        // one
        assertThat(org.operaton.bpm.engine.ProcessEngines.isRegisteredProcessEngine(second.getProcessEngineName()))
                .isFalse();
        assertThat(executor.isActive()).isFalse();
        Thread.sleep(500); // time for a job that would have been acquired
        RawRows raw = new RawRows(second.getDataSource());
        assertThat(raw.query("select count(*) as C from ACT_RU_VARIABLE").get(0).get("C"))
                .isEqualTo(0L);
        assertThat(raw.query("select count(*) as C from ACT_HI_VARINST").get(0).get("C"))
                .isEqualTo(0L);
    }

    @Test
    void twoPluginInstancesOnOneEngineFailLoudly() {
        StandaloneInMemProcessEngineConfiguration cfg = configuration(false);
        cfg.getProcessEnginePlugins().add(encryption());
        cfg.getProcessEnginePlugins().add(encryption());

        assertThatThrownBy(cfg::buildProcessEngine)
                .isInstanceOf(VariableEncryptionException.class)
                .hasMessageContaining("another variable encryption plugin instance");
    }

    /** Serves objects of the data format "fb", which no registry serializer handles: only the fallback does. */
    static final class FallbackObjectSerializer implements TypedValueSerializer<ObjectValue> {
        @Override
        public String getName() {
            return "fb-object";
        }

        @Override
        public ValueType getType() {
            return ValueType.OBJECT;
        }

        @Override
        public void writeValue(ObjectValue value, ValueFields fields) {
            fields.setByteArrayValue(value.getValueSerialized().getBytes(StandardCharsets.UTF_8));
            fields.setTextValue2(value.getObjectTypeName());
        }

        @Override
        public ObjectValue readValue(ValueFields fields, boolean deserialize, boolean transientValue) {
            return Variables.serializedObjectValue(new String(fields.getByteArrayValue(), StandardCharsets.UTF_8))
                    .serializationDataFormat("fb")
                    .objectTypeName(fields.getTextValue2())
                    .create();
        }

        @Override
        public boolean canHandle(TypedValue value) {
            return value instanceof ObjectValue object && "fb".equals(object.getSerializationDataFormat());
        }

        @Override
        public ObjectValue convertToTypedValue(UntypedValueImpl untypedValue) {
            throw new UnsupportedOperationException("not needed by the test");
        }

        @Override
        public String getSerializationDataformat() {
            return "fb";
        }

        @Override
        public boolean isMutableValue(ObjectValue value) {
            return false;
        }
    }

    private static AbstractProcessEnginePlugin fallbackServingObjects() {
        return new AbstractProcessEnginePlugin() {
            @Override
            public void postInit(ProcessEngineConfigurationImpl configuration) {
                FallbackObjectSerializer serializer = new FallbackObjectSerializer();
                configuration.setFallbackSerializerFactory(new VariableSerializerFactory() {
                    @Override
                    public TypedValueSerializer<?> getSerializer(String serializerName) {
                        return serializer.getName().equals(serializerName) ? serializer : null;
                    }

                    @Override
                    public TypedValueSerializer<?> getSerializer(TypedValue value) {
                        return serializer.canHandle(value) ? serializer : null;
                    }
                });
            }
        };
    }

    private void assertFallbackServedValueIsEncryptedAndReadable(boolean encryptionFirst) {
        StandaloneInMemProcessEngineConfiguration cfg = configuration(false);
        cfg.getProcessEnginePlugins()
                .add(
                        encryptionFirst
                                ? new CompositeProcessEnginePlugin(encryption(), fallbackServingObjects())
                                : new CompositeProcessEnginePlugin(fallbackServingObjects(), encryption()));
        ProcessEngine engine = build(cfg);
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("processes/applicant.bpmn20.xml")
                .deploy();
        String id = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "applicant-process",
                        Variables.createVariables()
                                .putValueTyped(
                                        "iban",
                                        Variables.serializedObjectValue("{\"iban\":\"FB-SECRET-123\"}")
                                                .serializationDataFormat("fb")
                                                .objectTypeName("x.Y")
                                                .create()))
                .getId();

        RawRows raw = new RawRows(cfg.getDataSource());
        assertThat(raw.runtimeVariable("iban").get("TYPE_")).isEqualTo("fb-object");
        assertThat(raw.runtimeVariable("iban").get("TEXT_")).isEqualTo(MARKER);
        assertThat(raw.everythingStored()).doesNotContain("FB-SECRET-123");
        // a fresh command looks the serializer up by name, through the fallback factory
        ObjectValue read = engine.getRuntimeService().getVariableTyped(id, "iban", false);
        assertThat(read.getValueSerialized()).isEqualTo("{\"iban\":\"FB-SECRET-123\"}");
    }

    @Test
    void aFallbackServedValueIsEncryptedAndReadableInACompositeInBothOrders() {
        assertFallbackServedValueIsEncryptedAndReadable(true);
        engines.forEach(ProcessEngine::close);
        new RawRows(((ProcessEngineConfigurationImpl) engines.get(0).getProcessEngineConfiguration()).getDataSource())
                .update("drop all objects");
        engines.clear();
        assertFallbackServedValueIsEncryptedAndReadable(false);
    }
}
