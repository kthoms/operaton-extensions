/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.internal;

import io.github.kthoms.operaton.connector.archive.service.ArchiveConnectorException;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;

/**
 * Turns a list output (the entries, the names of the file variables) into an object value in the JSON data format
 * before it is stored in a variable: readable in Cockpit and through the REST API, and needing no Java serialization,
 * which engines may disable. Fails with an explanation when the engine has no JSON serializer (Spin JSON). Stateless.
 */
public final class JsonValues {

    private JsonValues() {}

    /**
     * The value as a JSON object value.
     *
     * @param what how the message names the value, for example {@code "the entries"}
     * @throws ArchiveConnectorException when there is no engine configuration or no JSON serializer
     */
    public static ObjectValue json(Object value, String what, ProcessEngineConfigurationImpl configuration) {
        ObjectValue object = Variables.objectValue(value)
                .serializationDataFormat(Variables.SerializationDataFormats.JSON)
                .create();
        if (configuration == null) {
            throw new ArchiveConnectorException(
                    "Cannot store %s: no process engine configuration is active".formatted(what));
        }
        try {
            if (configuration.getVariableSerializers().findSerializerForValue(object) == null) {
                throw new ArchiveConnectorException(missingSerializer(what));
            }
        } catch (ProcessEngineException e) {
            throw new ArchiveConnectorException(missingSerializer(what), e);
        }
        return object;
    }

    private static String missingSerializer(String what) {
        return ("Cannot store %s: the engine has no serializer for the data format application/json. Add"
                        + " operaton-engine-plugin-spin and operaton-spin-dataformat-json-jackson")
                .formatted(what);
    }
}
