/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore.internal;

import io.github.kthoms.operaton.connector.vectorstore.VectorStoreException;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;

/**
 * Turns search matches into a variable value the engine can store. A list of maps stored as a plain
 * Java object needs Java serialization, which the engine disables by default, and its text can be
 * longer than a string variable holds (ACT_RU_VARIABLE.TEXT_: 2000 characters on Oracle, 4000 on the
 * other databases). Matches are therefore always stored as an object
 * value in the JSON data format, which needs a JSON serializer in the engine (Spin JSON,
 * {@code operaton-engine-plugin-spin} with {@code operaton-spin-dataformat-json-jackson}); without one
 * the call fails with an explanation instead of a serialization error at flush time. Stateless.
 */
public final class JsonValues {

    private JsonValues() {}

    /** An object value in the JSON data format for the document (a list of maps). */
    public static ObjectValue json(Object document, ProcessEngineConfigurationImpl configuration) {
        ObjectValue value = Variables.objectValue(document)
                .serializationDataFormat(Variables.SerializationDataFormats.JSON)
                .create();
        if (configuration == null) {
            throw new VectorStoreException("Cannot store the matches: no process engine configuration is active");
        }
        try {
            if (configuration.getVariableSerializers().findSerializerForValue(value) == null) {
                throw new VectorStoreException(missingSerializer());
            }
        } catch (ProcessEngineException e) {
            throw new VectorStoreException(missingSerializer(), e);
        }
        return value;
    }

    private static String missingSerializer() {
        return "Cannot store the matches as a JSON variable: the engine has no serializer for the data format "
                + "application/json. Add operaton-engine-plugin-spin and operaton-spin-dataformat-json-jackson.";
    }
}
