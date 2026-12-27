/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import org.finos.fluxnova.bpm.engine.variable.VariableMap;
import org.finos.fluxnova.bpm.engine.variable.Variables;
import org.finos.fluxnova.bpm.engine.variable.impl.value.FileValueImpl;
import org.finos.fluxnova.bpm.engine.variable.impl.value.ObjectValueImpl;
import org.finos.fluxnova.bpm.engine.variable.type.FileValueType;
import org.finos.fluxnova.bpm.engine.variable.type.ValueType;
import org.finos.fluxnova.bpm.engine.variable.value.FileValue;
import org.finos.fluxnova.bpm.engine.variable.value.ObjectValue;
import org.finos.fluxnova.bpm.engine.variable.value.TypedValue;

/**
 * Converts Fluxnova 7 typed values ({@code fluxnova-commons-typed-values}, on the class path as released) to Operaton
 * typed values and back, and variable maps entry by entry.
 *
 * <ul>
 *   <li>Untyped values (a raw value in a variable map) stay untyped; the raw value converts by its runtime class
 *       ({@link Bridge#toOperaton(Object, Class)} with {@code Object.class}).
 *   <li>Primitive values and the typed null value are created by the other side's value type of the same name, with
 *       the same value and the same transient flag ({@code NUMBER}, an abstract type, too).
 *   <li>File values keep file name, MIME type, encoding and bytes; object values keep the serialization format, the
 *       object type name, the serialized value and (when deserialized) the object, which converts by its runtime class.
 *   <li>Spin: with Spin on both sides ({@link #SPIN}) a Spin object and Operaton's JSON and XML values convert as
 *       {@link SpinConversions} describes.
 *   <li>Any other value type (a custom type, Spin's values without Spin on both sides) fails with an
 *       {@link IllegalArgumentException} naming it: it is never handed across unconverted.
 * </ul>
 *
 * <p>Typed values and variable maps are registered with value semantics ({@link Bridge#registerValue}): every
 * conversion builds a new value, so a variable map changed after it was passed once is converted again with its
 * changes.
 */
public final class Values {

    private static final Map<String, ValueType> FOREIGN_TYPES = valueTypes(ValueType.class, ValueType.class);
    private static final Map<String, org.operaton.bpm.engine.variable.type.ValueType> OPERATON_TYPES = valueTypes(
            org.operaton.bpm.engine.variable.type.ValueType.class,
            org.operaton.bpm.engine.variable.type.ValueType.class);

    /**
     * Whether both sides have Spin ({@code fluxnova-spin-core}, {@code operaton-engine-plugin-spin}, optional
     * dependencies): only then is {@link SpinConversions} loaded. Checked without initializing a Spin class.
     */
    static final boolean SPIN = present("org.finos.fluxnova.spin.Spin")
            && present("org.operaton.spin.Spin")
            && present("org.operaton.spin.plugin.variable.SpinValues");

    private Values() {}

    private static boolean present(String className) {
        try {
            Class.forName(className, false, Values.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException e) {
            // an absent optional dependency: Spin values are not converted and fail loudly as unsupported types
            return false;
        }
    }

    /** Registers the typed-value, variable-map and value-type conversions with {@link Bridge}. */
    static void registerAll() {
        Bridge.registerValue(
                TypedValue.class,
                org.operaton.bpm.engine.variable.value.TypedValue.class,
                o -> toForeign((org.operaton.bpm.engine.variable.value.TypedValue) o),
                f -> toOperaton((TypedValue) f));
        Bridge.registerValue(
                VariableMap.class,
                org.operaton.bpm.engine.variable.VariableMap.class,
                o -> toForeign((org.operaton.bpm.engine.variable.VariableMap) o),
                f -> toOperaton((VariableMap) f));
        Bridge.register(
                ValueType.class,
                org.operaton.bpm.engine.variable.type.ValueType.class,
                o -> toForeign((org.operaton.bpm.engine.variable.type.ValueType) o),
                f -> toOperaton((ValueType) f));
        if (SPIN) {
            SpinConversions.register();
        }
    }

    /** Converts a Fluxnova 7 typed value; {@code null} for {@code null}. */
    public static org.operaton.bpm.engine.variable.value.TypedValue toOperaton(TypedValue value) {
        if (value == null) {
            return null;
        }
        boolean isTransient = value.isTransient();
        ValueType type = value.getType();
        if (type == null) {
            if (SPIN && SpinConversions.isForeignSpin(value.getValue())) {
                return SpinConversions.toOperatonValue((org.finos.fluxnova.spin.Spin<?>) value.getValue(), isTransient);
            }
            return org.operaton.bpm.engine.variable.Variables.untypedValue(
                    Bridge.toOperaton(value.getValue(), Object.class), isTransient);
        }
        if (value instanceof FileValue file) {
            org.operaton.bpm.engine.variable.impl.value.FileValueImpl out =
                    new org.operaton.bpm.engine.variable.impl.value.FileValueImpl(
                            fileBytes(file),
                            (org.operaton.bpm.engine.variable.type.FileValueType)
                                    org.operaton.bpm.engine.variable.type.ValueType.FILE,
                            file.getFilename(),
                            file.getMimeType(),
                            file.getEncoding());
            out.setTransient(isTransient);
            return out;
        }
        if (value instanceof ObjectValue object) {
            org.operaton.bpm.engine.variable.impl.value.ObjectValueImpl out =
                    new org.operaton.bpm.engine.variable.impl.value.ObjectValueImpl(
                            object.isDeserialized() ? Bridge.toOperaton(object.getValue(), Object.class) : null,
                            object.getValueSerialized(),
                            object.getSerializationDataFormat(),
                            object.getObjectTypeName(),
                            object.isDeserialized());
            out.setTransient(isTransient);
            return out;
        }
        org.operaton.bpm.engine.variable.type.ValueType target = OPERATON_TYPES.get(type.getName());
        if (target == null || !type.isPrimitiveValueType() || !target.isPrimitiveValueType()) {
            throw unsupported(type.getName(), value, "Operaton");
        }
        return target.createValue(value.getValue(), transientInfo(isTransient));
    }

    /** Converts an Operaton typed value; {@code null} for {@code null}. */
    public static TypedValue toForeign(org.operaton.bpm.engine.variable.value.TypedValue value) {
        if (value == null) {
            return null;
        }
        boolean isTransient = value.isTransient();
        org.operaton.bpm.engine.variable.type.ValueType type = value.getType();
        if (type == null) {
            return Variables.untypedValue(Bridge.toForeign(value.getValue(), Object.class), isTransient);
        }
        if (value instanceof org.operaton.bpm.engine.variable.value.FileValue file) {
            FileValueImpl out = new FileValueImpl(
                    fileBytes(file),
                    (FileValueType) ValueType.FILE,
                    file.getFilename(),
                    file.getMimeType(),
                    file.getEncoding());
            out.setTransient(isTransient);
            return out;
        }
        if (SPIN && SpinConversions.isSpinValue(value)) {
            return SpinConversions.toForeign(value);
        }
        if (value instanceof org.operaton.bpm.engine.variable.value.ObjectValue object) {
            ObjectValueImpl out = new ObjectValueImpl(
                    object.isDeserialized() ? Bridge.toForeign(object.getValue(), Object.class) : null,
                    object.getValueSerialized(),
                    object.getSerializationDataFormat(),
                    object.getObjectTypeName(),
                    object.isDeserialized());
            out.setTransient(isTransient);
            return out;
        }
        ValueType target = FOREIGN_TYPES.get(type.getName());
        if (target == null || !type.isPrimitiveValueType() || !target.isPrimitiveValueType()) {
            throw unsupported(type.getName(), value, "Fluxnova 7");
        }
        return target.createValue(value.getValue(), transientInfo(isTransient));
    }

    /** Converts a Fluxnova 7 variable map entry by entry into a new Operaton variable map; {@code null} for null. */
    public static org.operaton.bpm.engine.variable.VariableMap toOperaton(VariableMap variables) {
        if (variables == null) {
            return null;
        }
        org.operaton.bpm.engine.variable.VariableMap out = org.operaton.bpm.engine.variable.Variables.createVariables();
        for (String name : variables.keySet()) {
            TypedValue value = variables.getValueTyped(name);
            out.putValueTyped(name, toOperaton(value));
        }
        return out;
    }

    /** Converts an Operaton variable map entry by entry into a new Fluxnova 7 variable map; {@code null} for null. */
    public static VariableMap toForeign(org.operaton.bpm.engine.variable.VariableMap variables) {
        if (variables == null) {
            return null;
        }
        VariableMap out = Variables.createVariables();
        for (String name : variables.keySet()) {
            org.operaton.bpm.engine.variable.value.TypedValue value = variables.getValueTyped(name);
            out.putValueTyped(name, toForeign(value));
        }
        return out;
    }

    /** The Fluxnova 7 value type of the same name; fails for a type Fluxnova 7's typed values do not declare. */
    public static ValueType toForeign(org.operaton.bpm.engine.variable.type.ValueType type) {
        if (type == null) {
            return null;
        }
        ValueType out = FOREIGN_TYPES.get(type.getName());
        if (out == null) {
            throw new IllegalArgumentException("no Fluxnova 7 value type named '" + type.getName() + "' ("
                    + type.getClass().getName() + ")");
        }
        return out;
    }

    /** The Operaton value type of the same name; fails for a type Operaton's typed values do not declare. */
    public static org.operaton.bpm.engine.variable.type.ValueType toOperaton(ValueType type) {
        if (type == null) {
            return null;
        }
        org.operaton.bpm.engine.variable.type.ValueType out = OPERATON_TYPES.get(type.getName());
        if (out == null) {
            throw new IllegalArgumentException("no Operaton value type named '" + type.getName() + "' ("
                    + type.getClass().getName() + ")");
        }
        return out;
    }

    private static IllegalArgumentException unsupported(String typeName, Object value, String side) {
        return new IllegalArgumentException("cannot convert a typed value of type '" + typeName + "' ("
                + value.getClass().getName() + ") to " + side + ": the Fluxnova 7 bridge converts untyped, primitive,"
                + " null, file and object values");
    }

    private static Map<String, Object> transientInfo(boolean isTransient) {
        Map<String, Object> info = new HashMap<>();
        info.put(ValueType.VALUE_INFO_TRANSIENT, isTransient);
        return Collections.unmodifiableMap(info);
    }

    private static byte[] fileBytes(FileValue file) {
        if (file instanceof FileValueImpl impl) {
            return impl.getByteArray();
        }
        return read(file.getValue());
    }

    private static byte[] fileBytes(org.operaton.bpm.engine.variable.value.FileValue file) {
        if (file instanceof org.operaton.bpm.engine.variable.impl.value.FileValueImpl impl) {
            return impl.getByteArray();
        }
        return read(file.getValue());
    }

    private static byte[] read(InputStream in) {
        if (in == null) {
            return null;
        }
        try (in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            in.transferTo(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read the content of a file value", e);
        }
    }

    /** The {@code ValueType} constants of a typed-values library, by name. */
    private static <T> Map<String, T> valueTypes(Class<?> holder, Class<T> type) {
        Map<String, T> out = new HashMap<>();
        for (Field field : holder.getFields()) {
            if (Modifier.isStatic(field.getModifiers()) && type.isAssignableFrom(field.getType())) {
                try {
                    T valueType = type.cast(field.get(null));
                    String name = (String) type.getMethod("getName").invoke(valueType);
                    if (out.put(name, valueType) != null) {
                        throw new IllegalStateException("two value types named '" + name + "' in " + holder.getName());
                    }
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException("cannot read " + holder.getName() + "." + field.getName(), e);
                }
            }
        }
        return Collections.unmodifiableMap(out);
    }
}
