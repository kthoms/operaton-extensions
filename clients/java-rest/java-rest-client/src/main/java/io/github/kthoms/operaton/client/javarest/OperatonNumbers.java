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
        // arrays and tree nodes have serializers of their own, which would write NaN as the string "NaN"
        module.addSerializer(double[].class, new Doubles());
        module.addSerializer(float[].class, new Floats());
        module.addSerializer(com.fasterxml.jackson.databind.node.DoubleNode.class, new DoubleNodes());
        module.addSerializer(com.fasterxml.jackson.databind.node.FloatNode.class, new FloatNodes());
        return module;
    }

    /**
     * An empty string is not a number and not a boolean: a foreign or broken answer ({@code {"count":""}}) is unreadable, it does
     * not become a model with a missing value.
     */
    public static void refuseEmptyStringsAsNumbers(com.fasterxml.jackson.databind.ObjectMapper mapper) {
        for (com.fasterxml.jackson.databind.type.LogicalType type : java.util.List.of(
                com.fasterxml.jackson.databind.type.LogicalType.Integer,
                com.fasterxml.jackson.databind.type.LogicalType.Float,
                com.fasterxml.jackson.databind.type.LogicalType.Boolean)) {
            mapper.coercionConfigFor(type)
                    .setCoercion(
                            com.fasterxml.jackson.databind.cfg.CoercionInputShape.EmptyString,
                            com.fasterxml.jackson.databind.cfg.CoercionAction.Fail);
        }
    }

    private static void requireFinite(JsonGenerator generator, double d) throws JsonMappingException {
        if (Double.isNaN(d) || Double.isInfinite(d)) {
            throw JsonMappingException.from(generator, "NaN and Infinity are not JSON numbers and are not sent");
        }
    }

    private static final class Doubles extends StdSerializer<double[]> {
        private static final long serialVersionUID = 1L;

        Doubles() {
            super(double[].class);
        }

        @Override
        public void serialize(double[] values, JsonGenerator generator, SerializerProvider provider)
                throws IOException {
            generator.writeStartArray();
            for (double d : values) {
                requireFinite(generator, d);
                generator.writeNumber(d);
            }
            generator.writeEndArray();
        }
    }

    private static final class Floats extends StdSerializer<float[]> {
        private static final long serialVersionUID = 1L;

        Floats() {
            super(float[].class);
        }

        @Override
        public void serialize(float[] values, JsonGenerator generator, SerializerProvider provider) throws IOException {
            generator.writeStartArray();
            for (float f : values) {
                requireFinite(generator, f);
                generator.writeNumber(f);
            }
            generator.writeEndArray();
        }
    }

    private static final class DoubleNodes extends StdSerializer<com.fasterxml.jackson.databind.node.DoubleNode> {
        private static final long serialVersionUID = 1L;

        DoubleNodes() {
            super(com.fasterxml.jackson.databind.node.DoubleNode.class);
        }

        @Override
        public void serialize(
                com.fasterxml.jackson.databind.node.DoubleNode node,
                JsonGenerator generator,
                SerializerProvider provider)
                throws IOException {
            requireFinite(generator, node.doubleValue());
            generator.writeNumber(node.doubleValue());
        }
    }

    private static final class FloatNodes extends StdSerializer<com.fasterxml.jackson.databind.node.FloatNode> {
        private static final long serialVersionUID = 1L;

        FloatNodes() {
            super(com.fasterxml.jackson.databind.node.FloatNode.class);
        }

        @Override
        public void serialize(
                com.fasterxml.jackson.databind.node.FloatNode node,
                JsonGenerator generator,
                SerializerProvider provider)
                throws IOException {
            requireFinite(generator, node.floatValue());
            generator.writeNumber(node.floatValue());
        }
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
