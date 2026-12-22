/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.ser.std.StdSerializer;
import java.io.IOException;

/**
 * {@code NaN} and the infinities are not JSON numbers. Jackson would write them as strings or bare tokens, and an engine that
 * reads them as a string or as nothing would store a wrong value without an error, so a body that contains one is refused.
 */
public final class OperatonNumbers {

    private OperatonNumbers() {
        throw new AssertionError("static methods only");
    }

    /** The Jackson module that refuses non-finite {@code double} and {@code float} values. Registered by {@code ApiClient}. */
    public static SimpleModule module() {
        SimpleModule module = new SimpleModule("OperatonNumbers");
        module.addSerializer(Double.class, new Finite<>(Double.class));
        module.addSerializer(Double.TYPE, new Finite<>(Double.class));
        module.addSerializer(Float.class, new Finite<>(Float.class));
        module.addSerializer(Float.TYPE, new Finite<>(Float.class));
        return module;
    }

    private static final class Finite<T extends Number> extends StdSerializer<T> {
        private static final long serialVersionUID = 1L;

        Finite(Class<T> type) {
            super(type);
        }

        @Override
        public void serialize(T value, JsonGenerator generator, SerializerProvider provider) throws IOException {
            double d = value.doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                throw JsonMappingException.from(generator, "NaN and Infinity are not JSON numbers and are not sent");
            }
            if (value instanceof Float) {
                generator.writeNumber(value.floatValue());
            } else {
                generator.writeNumber(d);
            }
        }
    }
}
