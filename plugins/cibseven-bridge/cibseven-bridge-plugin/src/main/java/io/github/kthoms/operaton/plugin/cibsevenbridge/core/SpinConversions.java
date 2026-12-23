/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core;

import org.operaton.spin.plugin.variable.SpinValues;
import org.operaton.spin.plugin.variable.type.SpinValueType;
import org.operaton.spin.plugin.variable.value.SpinValue;

/**
 * Spin values across the boundary. Loaded only when both sides have Spin on the class path ({@link Values#SPIN}): CIB
 * seven's {@code cibseven-spin-core} and Operaton's {@code operaton-engine-plugin-spin} (which brings
 * {@code operaton-spin-core}). Every other class refers to the Spin types only through this class, behind that check,
 * so the optional dependencies may be absent.
 *
 * <ul>
 *   <li>A Spin object ({@code SpinJsonNode}, {@code SpinXmlElement}) converts through its serialized form and its data
 *       format name ({@code application/json}, {@code application/xml}): the other side parses it with
 *       {@code Spin.S(text, dataFormatName)}, so the data format must be on that side too, or the conversion fails.
 *   <li>An Operaton JSON or XML typed value ({@code SpinValueType.JSON}/{@code XML}) has no CIB seven counterpart in
 *       the engine API (CIB seven declares it in {@code cibseven-engine-plugin-spin}): it converts to an untyped value
 *       holding the CIB seven Spin object, parsed from the value or, when not deserialized, from its serialized form,
 *       with the same transient flag; {@code getVariable} then returns the Spin object, as in CIB seven.
 *   <li>An untyped CIB seven value holding a Spin object converts to Operaton's JSON or XML typed value of that data
 *       format, with the same transient flag.
 * </ul>
 */
final class SpinConversions {

    private static final String JSON = "application/json";
    private static final String XML = "application/xml";

    private SpinConversions() {}

    /** Registers the Spin object mapping with {@link Bridge}; call only when {@link Values#SPIN}. */
    static void register() {
        Bridge.registerValue(
                org.cibseven.spin.Spin.class,
                org.operaton.spin.Spin.class,
                o -> toForeign((org.operaton.spin.Spin<?>) o),
                f -> toOperaton((org.cibseven.spin.Spin<?>) f));
    }

    static org.operaton.spin.Spin<?> toOperaton(org.cibseven.spin.Spin<?> spin) {
        return org.operaton.spin.Spin.S(spin.toString(), spin.getDataFormatName());
    }

    static org.cibseven.spin.Spin<?> toForeign(org.operaton.spin.Spin<?> spin) {
        return org.cibseven.spin.Spin.S(spin.toString(), spin.getDataFormatName());
    }

    /** Whether an Operaton typed value is a Spin JSON or XML value. */
    static boolean isSpinValue(org.operaton.bpm.engine.variable.value.TypedValue value) {
        return value instanceof SpinValue;
    }

    /** Whether a raw CIB seven value is a Spin object. */
    static boolean isForeignSpin(Object value) {
        return value instanceof org.cibseven.spin.Spin<?>;
    }

    /** An Operaton Spin value as an untyped CIB seven value holding the CIB seven Spin object. */
    static org.cibseven.bpm.engine.variable.value.TypedValue toForeign(
            org.operaton.bpm.engine.variable.value.TypedValue value) {
        SpinValue spin = (SpinValue) value;
        String format = dataFormatName(spin);
        org.cibseven.spin.Spin<?> foreign = spin.isDeserialized()
                ? (spin.getValue() == null ? null : toForeign(spin.getValue()))
                : (spin.getValueSerialized() == null
                        ? null
                        : org.cibseven.spin.Spin.S(spin.getValueSerialized(), format));
        return org.cibseven.bpm.engine.variable.Variables.untypedValue(foreign, spin.isTransient());
    }

    /** An untyped CIB seven value holding a Spin object as Operaton's JSON or XML value. */
    static org.operaton.bpm.engine.variable.value.TypedValue toOperatonValue(
            org.cibseven.spin.Spin<?> spin, boolean isTransient) {
        String format = spin.getDataFormatName();
        if (JSON.equals(format)) {
            return SpinValues.jsonValue((org.operaton.spin.json.SpinJsonNode) toOperaton(spin), isTransient)
                    .create();
        }
        if (XML.equals(format)) {
            return SpinValues.xmlValue((org.operaton.spin.xml.SpinXmlElement) toOperaton(spin), isTransient)
                    .create();
        }
        throw new IllegalArgumentException("cannot convert a Spin value of data format '" + format
                + "' to Operaton: the CIB seven bridge converts " + JSON + " and " + XML);
    }

    private static String dataFormatName(SpinValue spin) {
        if (spin.getSerializationDataFormat() != null) {
            return spin.getSerializationDataFormat();
        }
        if (spin.getType() == SpinValueType.JSON) {
            return JSON;
        }
        if (spin.getType() == SpinValueType.XML) {
            return XML;
        }
        throw new IllegalArgumentException("Spin value of unknown type " + spin.getType());
    }
}
