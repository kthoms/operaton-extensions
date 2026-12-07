/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint.rules;

import static org.operaton.bpm.model.bpmn.impl.BpmnModelConstants.OPERATON_NS;

import org.operaton.bpm.model.xml.instance.ModelElementInstance;

/** Small helpers shared by the rules. */
final class Attributes {

    private Attributes() {}

    static boolean isSet(String value) {
        return value != null && !value.isBlank();
    }

    /** The value of an attribute in the Operaton namespace, or null when absent. */
    static String operaton(ModelElementInstance element, String name) {
        return element.getAttributeValueNs(OPERATON_NS, name);
    }

    static boolean isExpression(String value) {
        return value.contains("${") || value.contains("#{");
    }
}
