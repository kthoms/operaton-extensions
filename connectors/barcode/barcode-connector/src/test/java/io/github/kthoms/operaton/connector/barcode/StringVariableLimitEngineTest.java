/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.barcode.connector.BarcodeConnector;
import io.github.kthoms.operaton.connector.barcode.internal.ConnectorWiring;
import io.github.kthoms.operaton.connector.barcode.service.BarcodeService;
import io.github.kthoms.operaton.connector.barcode.service.BarcodeType;
import io.github.kthoms.operaton.connector.barcode.service.ImageFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.connect.Connectors;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * The string-variable-limit inside a real engine (H2): a decoded text up to the limit is a string variable, one
 * character more is a JSON object value that reads back as the same text; the connector refuses such a text unless the
 * call names a {@code textVariable}; without Spin JSON a longer text fails with an explanation; a limit outside 1 to
 * 4000 stops the engine. The variables are flushed to the database at the user task, where an over-long string would
 * fail.
 */
class StringVariableLimitEngineTest {

    static final BarcodePlugin DEFAULT_PLUGIN = new BarcodePlugin();
    static final ProcessEngine DEFAULT_LIMIT = deploy(build("barcode-limit-default", DEFAULT_PLUGIN, true));
    static final ProcessEngine NO_SPIN = deploy(build("barcode-limit-nospin", new BarcodePlugin(), false));

    private static ProcessEngine build(String name, BarcodePlugin plugin, boolean spin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        plugins.add(new ConnectProcessEnginePlugin());
        if (spin) {
            plugins.add(new SpinProcessEnginePlugin());
        }
        plugins.add(plugin);
        configuration.setProcessEnginePlugins(plugins);
        configuration.setBeans(new HashMap<>());
        return configuration.buildProcessEngine();
    }

    private static ProcessEngine deploy(ProcessEngine engine) {
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/decode-delegate-plain.bpmn")
                .addClasspathResource("bpmn/decode-connector-text-variable.bpmn")
                .addClasspathResource("bpmn/decode-connector-gs1-variables.bpmn")
                .deploy();
        return engine;
    }

    /** The connectors are shared by the JVM; other tests of this class close plugins, which takes them back. */
    @BeforeEach
    void wireTheConnectorsToTheDefaultPlugin() {
        ConnectorWiring.wire(DEFAULT_PLUGIN.getService(), DEFAULT_PLUGIN.getStringVariableLimit());
    }

    @AfterAll
    static void stop() {
        DEFAULT_LIMIT.close();
        NO_SPIN.close();
        DEFAULT_PLUGIN.close();
    }

    /** A QR code of {@code length} characters: alphanumeric mode at level L holds up to 4296 of them. */
    private static byte[] qrOfLength(int length) {
        try (BarcodeService service = new BarcodeService(BarcodeService.Settings.defaults())) {
            return service.encode(new BarcodeService.EncodeRequest(
                            BarcodeType.QR_CODE, "X".repeat(length), ImageFormat.PNG, 800, 800, null, "L", false))
                    .bytes();
        }
    }

    @ParameterizedTest(name = "{0} characters stored as a string: {1}")
    @CsvSource({"1, true", "2000, true", "2001, false"})
    void aDecodedTextUpToTheLimitIsAStringAndLongerTextAJsonObjectValue(int length, boolean string) {
        ProcessInstance instance = DEFAULT_LIMIT
                .getRuntimeService()
                .startProcessInstanceByKey("decode-delegate-plain", Variables.putValue("image", qrOfLength(length)));

        TypedValue stored = DEFAULT_LIMIT.getRuntimeService().getVariableTyped(instance.getId(), "barcodeText");
        if (string) {
            assertThat(stored).isInstanceOf(StringValue.class);
        } else {
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        }
        assertThat(stored.getValue()).isEqualTo("X".repeat(length));
        assertThat(DEFAULT_LIMIT
                        .getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("barcodeText")
                        .singleResult()
                        .getValue())
                .isEqualTo("X".repeat(length));
    }

    @Test
    void theConnectorStoresALongTextInTheNamedVariable() {
        ProcessInstance instance = DEFAULT_LIMIT
                .getRuntimeService()
                .startProcessInstanceByKey(
                        "decode-connector-text-variable", Variables.putValue("scan", qrOfLength(2500)));

        TypedValue stored = DEFAULT_LIMIT.getRuntimeService().getVariableTyped(instance.getId(), "decodedText");
        assertThat(stored).isInstanceOf(ObjectValue.class);
        assertThat(stored.getValue()).isEqualTo("X".repeat(2500));
        assertThat(DEFAULT_LIMIT.getRuntimeService().getVariable(instance.getId(), "found"))
                .isEqualTo(true);
    }

    @Test
    void aLongGs1TextIsStoredInTheNamedVariablesAndRefusedWithoutThem() {
        byte[] qr;
        try (BarcodeService service = new BarcodeService(BarcodeService.Settings.defaults())) {
            qr = service.encode(new BarcodeService.EncodeRequest(
                            BarcodeType.QR_CODE, "(10)" + "X".repeat(2100), ImageFormat.PNG, 900, 900, null, "L", true))
                    .bytes();
        }

        ProcessInstance instance = DEFAULT_LIMIT
                .getRuntimeService()
                .startProcessInstanceByKey("decode-connector-gs1-variables", Variables.putValue("scan", qr));

        assertThat(DEFAULT_LIMIT.getRuntimeService().getVariable(instance.getId(), "decodedText"))
                .isEqualTo("10" + "X".repeat(2100));
        TypedValue elements = DEFAULT_LIMIT.getRuntimeService().getVariableTyped(instance.getId(), "decodedElements");
        assertThat(elements).isInstanceOf(ObjectValue.class);
        assertThat(elements.getValue()).isEqualTo(java.util.Map.of("10", "X".repeat(2100)));
        BarcodeConnector connector = (BarcodeConnector) Connectors.getConnector(BarcodeConnector.DECODE_ID);
        assertThatThrownBy(() -> connector.createRequest().with("image", qr).execute())
                .hasMessageContaining("The decoded text has 2102 characters");
    }

    @Test
    void aGs1TextOverTheLimitIsRefusedUnlessTheElementsVariableReceivesTheData() {
        // text = "10" + 1998 characters = 2000 (fits), gs1Text = "(10)" + 1998 = 2002 (does not)
        byte[] qr;
        try (BarcodeService service = new BarcodeService(BarcodeService.Settings.defaults())) {
            qr = service.encode(new BarcodeService.EncodeRequest(
                            BarcodeType.QR_CODE, "(10)" + "X".repeat(1998), ImageFormat.PNG, 900, 900, null, "L", true))
                    .bytes();
        }

        // textVariable only: it receives the encoded text, not gs1Text, so a mapped ${gs1Text} could fail late
        assertThatThrownBy(() -> DEFAULT_LIMIT
                        .getRuntimeService()
                        .startProcessInstanceByKey("decode-connector-text-variable", Variables.putValue("scan", qr)))
                .hasMessageContaining("The GS1 text has 2002 characters, more than the string-variable-limit of 2000");
        // the elements variable receives the GS1 data
        ProcessInstance instance = DEFAULT_LIMIT
                .getRuntimeService()
                .startProcessInstanceByKey("decode-connector-gs1-variables", Variables.putValue("scan", qr));
        assertThat((TypedValue) DEFAULT_LIMIT.getRuntimeService().getVariableTyped(instance.getId(), "decodedElements"))
                .isInstanceOf(ObjectValue.class);
        // gs1Text exactly at the limit passes
        byte[] fits;
        try (BarcodeService service = new BarcodeService(BarcodeService.Settings.defaults())) {
            fits = service.encode(new BarcodeService.EncodeRequest(
                            BarcodeType.QR_CODE, "(10)" + "X".repeat(1996), ImageFormat.PNG, 900, 900, null, "L", true))
                    .bytes();
        }
        ProcessInstance atLimit = DEFAULT_LIMIT
                .getRuntimeService()
                .startProcessInstanceByKey("decode-connector-text-variable", Variables.putValue("scan", fits));
        assertThat(DEFAULT_LIMIT.getRuntimeService().getVariable(atLimit.getId(), "found"))
                .isEqualTo(true);
    }

    @Test
    void theConnectorRefusesALongTextWithoutATextVariable() {
        BarcodeConnector connector = (BarcodeConnector) Connectors.getConnector(BarcodeConnector.DECODE_ID);

        assertThatThrownBy(() -> connector
                        .createRequest()
                        .with("image", qrOfLength(2001))
                        .execute())
                .hasMessage("Connector 'barcode-decode' failed: The decoded text has 2001 characters, more than the"
                        + " string-variable-limit of 2000 that a string variable of the process can hold: name a"
                        + " variable to store it in with the parameter textVariable");
        Object text = connector
                .createRequest()
                .with("image", qrOfLength(2000))
                .execute()
                .getResponseParameters()
                .get("text");
        assertThat(text).isEqualTo("X".repeat(2000));
    }

    @Test
    void aTextOverTheLimitOnAnEngineWithoutAJsonSerializerFailsWithAnExplanation() {
        assertThatThrownBy(() -> NO_SPIN.getRuntimeService()
                        .startProcessInstanceByKey(
                                "decode-delegate-plain", Variables.putValue("image", qrOfLength(2001))))
                .hasMessageContaining("Cannot store a text of 2001 characters (more than 2000")
                .hasMessageContaining("operaton-spin-dataformat-json-jackson");
        ProcessInstance instance = NO_SPIN.getRuntimeService()
                .startProcessInstanceByKey("decode-delegate-plain", Variables.putValue("image", qrOfLength(2000)));
        assertThat((TypedValue) NO_SPIN.getRuntimeService().getVariableTyped(instance.getId(), "barcodeText"))
                .isInstanceOf(StringValue.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000StopsTheEngineFromStarting(int limit) {
        BarcodePlugin plugin = new BarcodePlugin();
        plugin.setStringVariableLimit(limit);

        assertThatThrownBy(() -> build("barcode-limit-invalid-" + Math.abs(limit), plugin, true))
                .isInstanceOf(BarcodeConnectorException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4000})
    void theBoundsAreAccepted(int limit) {
        BarcodePlugin plugin = new BarcodePlugin();
        plugin.setStringVariableLimit(limit);
        ProcessEngine engine = build("barcode-limit-bound-" + limit, plugin, true);
        try {
            assertThat(plugin.getStringVariableLimit()).isEqualTo(limit);
        } finally {
            engine.close();
            plugin.close();
        }
    }
}
