/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * The metadata map on an engine whose Java serialization format is switched off (the safe setting): it is stored as an
 * object value in the JSON data format, which needs no Java serialization and reads in Cockpit and through the REST
 * API as JSON.
 */
class MetadataVariableEngineTest {

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engineWithoutJavaSerialization(new TikaConnectorPlugin());

    private static final byte[] EML = Fixtures.eml("Invoice 4711", "Please find the invoice.");

    private static void assertStoredAsJson(ProcessInstance instance, String variable) {
        TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), variable);
        assertThat(stored).isInstanceOf(ObjectValue.class);
        assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        assertThat(((ObjectValue) stored).getObjectTypeName()).startsWith("java.util.TreeMap");
        @SuppressWarnings("unchecked")
        Map<String, Object> metadata = (Map<String, Object>) stored.getValue();
        assertThat(metadata)
                .containsEntry("dc:title", "Invoice 4711")
                .containsEntry("Message-To", List.of("bob@example.org", "carol@example.org"));
        assertThat(new java.util.ArrayList<>(metadata.keySet())).isSorted();

        // what Cockpit and the REST API read: the serialized value, which is plain JSON
        ObjectValue serialized = engine.getRuntimeService().getVariableTyped(instance.getId(), variable, false);
        assertThat(serialized.isDeserialized()).isFalse();
        assertThat(serialized.getValueSerialized())
                .startsWith("{")
                .contains("\"dc:title\":\"Invoice 4711\"")
                .contains("\"Message-To\":[\"bob@example.org\",\"carol@example.org\"]");
    }

    @Test
    @Deployment(resources = "bpmn/delegate-plain.bpmn")
    void theDelegateStoresTheMetadataAsJson() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "delegate-plain",
                        Variables.putValue("operation", "EXTRACT_METADATA").putValue("document", EML));

        assertStoredAsJson(instance, "tikaMetadata");
    }

    @Test
    @Deployment(resources = "bpmn/metadata-connector-variable.bpmn")
    void theConnectorStoresTheMetadataAsJsonInTheVariableTheCallNames() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("metadata-connector-variable", Variables.putValue("document", EML));

        assertStoredAsJson(instance, "documentMetadata");
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "mediaType"))
                .isEqualTo("message/rfc822");
    }

    @Test
    @Deployment(resources = "bpmn/metadata-connector.bpmn")
    void aPlainOutputMappingOfTheMapIsAJavaObjectVariableThatOnlyJavaClientsRead() {
        // the output mapping of a connector reads the response as plain values: a map becomes a Java object variable,
        // which is why the connector has the metadataVariable parameter
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("metadata-connector", Variables.putValue("document", EML));

        ObjectValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "metadata", false);
        assertThat(stored.getSerializationDataFormat()).isEqualTo("application/x-java-serialized-object");
    }
}
