/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.internal;

import java.util.ArrayList;
import java.util.List;
import org.operaton.bpm.engine.delegate.Expression;
import org.operaton.bpm.engine.impl.bpmn.parser.BpmnParse;
import org.operaton.bpm.engine.impl.bpmn.parser.FieldDeclaration;
import org.operaton.bpm.engine.impl.el.ExpressionManager;
import org.operaton.bpm.engine.impl.el.FixedValue;
import org.operaton.bpm.engine.impl.util.xml.Element;

/**
 * Re-reads the {@code fluxnova:field} children of an element with the rules of Operaton's
 * {@code BpmnParse.parseFieldDeclarations}: the fields live under {@code extensionElements} (or directly under the
 * element when it has none); each has a {@code name} and either a string ({@code stringValue} attribute or
 * {@code string} child, a {@link FixedValue}) or an expression ({@code expression} attribute or child, created by the
 * engine's {@link ExpressionManager}). A field Operaton rejected is skipped here: Operaton's parse already reported it
 * as a deployment error.
 *
 * <p>Needed because Operaton's delegate-expression behaviour and execution listener keep their fields private.
 */
final class FieldDeclarations {

    private static final String EXTENSION_ELEMENTS = "extensionElements";

    private FieldDeclarations() {}

    static List<FieldDeclaration> parse(Element element, ExpressionManager expressionManager) {
        List<FieldDeclaration> fields = new ArrayList<>();
        Element container = element.element(EXTENSION_ELEMENTS);
        if (container == null) {
            container = element;
        }
        for (Element field : container.elementsNS(BpmnParse.OPERATON_BPMN_EXTENSIONS_NS, "field")) {
            String name = field.attribute("name");
            String string = valueOf(field, "stringValue", "string");
            if (string != null) {
                fields.add(new FieldDeclaration(name, Expression.class.getName(), new FixedValue(string)));
                continue;
            }
            String expression = valueOf(field, BpmnParse.PROPERTYNAME_EXPRESSION, BpmnParse.PROPERTYNAME_EXPRESSION);
            if (expression != null && !expression.trim().isEmpty()) {
                fields.add(new FieldDeclaration(
                        name, Expression.class.getName(), expressionManager.createExpression(expression)));
            }
        }
        return fields;
    }

    /** {@code BpmnParse.getStringValueFromAttributeOrElement}: the attribute or the child's text, never both. */
    private static String valueOf(Element field, String attributeName, String elementName) {
        String attribute = field.attribute(attributeName);
        Element child = field.elementNS(BpmnParse.OPERATON_BPMN_EXTENSIONS_NS, elementName);
        if (attribute != null && child != null) {
            return null; // rejected by Operaton's parse ("only use one")
        }
        if (child != null) {
            String text = child.getText();
            return text == null || text.isEmpty() ? null : text;
        }
        return attribute == null || attribute.isEmpty() ? null : attribute;
    }
}
