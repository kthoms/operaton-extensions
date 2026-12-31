/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.internal;

import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.bpm.engine.variable.value.ObjectValue;

/**
 * The one place every output of an operation passes through on its way into a process variable (the delegates'
 * variables and the {@code imageVariable}, {@code textVariable} and {@code gs1ElementsVariable} parameters of the
 * connectors): a text through {@link LongText} (a string up to the string-variable-limit, a JSON object value beyond
 * it), the GS1 element map as an object value in the JSON data format (readable in Cockpit and through the REST API,
 * and needing no Java serialization, which engines may disable), everything else as it is. Both conversions need a JSON
 * serializer in the engine (Spin JSON) and fail with an explanation without one. Stateless.
 */
public final class Outputs {

    private Outputs() {}

    /**
     * A value for a variable.
     *
     * @param limit the longest text stored as a string, see {@link LongText#checkLimit}
     */
    public static Object value(Object output, int limit, ProcessEngineConfigurationImpl configuration) {
        if (output instanceof Map<?, ?> map) {
            ObjectValue value = Variables.objectValue(map)
                    .serializationDataFormat(Variables.SerializationDataFormats.JSON)
                    .create();
            LongText.requireSerializer(value, configuration, "a map of " + map.size() + " GS1 elements");
            return value;
        }
        return LongText.value(output, limit, configuration);
    }

    /** A file variable value for a generated image. */
    public static FileValue image(byte[] bytes, String fileName, String mediaType) {
        return Variables.fileValue(fileName).file(bytes).mimeType(mediaType).create();
    }
}
