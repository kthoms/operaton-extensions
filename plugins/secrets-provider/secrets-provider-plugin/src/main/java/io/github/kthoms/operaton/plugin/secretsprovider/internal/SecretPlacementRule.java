/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderException;
import java.util.List;
import java.util.Set;
import org.operaton.bpm.engine.BpmnParseException;
import org.operaton.bpm.engine.impl.bpmn.parser.BpmnParseListener;
import org.operaton.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity;
import org.operaton.bpm.engine.impl.util.xml.Element;

/**
 * BPMN parse listener that refuses a deployment calling {@code secret(...)} anywhere but in the one accepted form: the
 * whole value of an activity's input parameter (or of an entry or value of its map or list) written as
 * <code>${secret('&lt;literal name&gt;')}</code> with a valid name. Everything else is refused with an error naming
 * the element and the place: other attributes and expression texts (task names, listeners, conditions, form
 * properties, business keys, ...), scripts, connector input parameters, computed names, and expressions that do more
 * than read the secret.
 *
 * <p>This is the early, friendly error; the guarantee is the runtime rule of {@link SecretsSession#resolve}, which
 * refuses every call outside such an input parameter however it was written. Documentation and text annotations are
 * not checked. Thread-safe (stateless).
 */
public final class SecretPlacementRule implements BpmnParseListener {

    private static final Set<String> NOT_EXPRESSIONS = Set.of("documentation", "textAnnotation");
    private static final Set<String> CONTAINERS = Set.of("map", "list", "entry", "value");

    @Override
    public void parseRootElement(Element rootElement, List<ProcessDefinitionEntity> processDefinitions) {
        check(rootElement, false, false, null);
    }

    private static void check(Element element, boolean inInputParameter, boolean inConnector, String scopeId) {
        String tag = element.getTagName();
        if (NOT_EXPRESSIONS.contains(tag)) {
            return;
        }
        String id = element.attribute("id") != null ? element.attribute("id") : scopeId;
        for (String key : element.attributes()) {
            if (SecretCalls.expressionCallsSecret(element.attribute(key))) {
                throw refusal(
                        "the attribute '" + key.substring(key.lastIndexOf(':') + 1) + "' of <" + tag + ">",
                        id,
                        element);
            }
        }
        boolean parameter = tag.equals("inputParameter");
        boolean connector = inConnector || tag.equals("connector");
        String text = element.getText();
        if (SecretCalls.expressionCallsSecret(text)) {
            boolean acceptedPlace = (parameter || (inInputParameter && CONTAINERS.contains(tag))) && !connector;
            if (!acceptedPlace) {
                throw refusal("the text of <" + tag + ">" + (connector ? " of a connector" : ""), id, element);
            }
            String name = SecretCalls.literalName(text);
            if (name == null) {
                throw refusal(
                        "the input parameter text '" + text.strip() + "' (only ${secret('<name>')} with a literal"
                                + " name is accepted, nothing else in the expression)",
                        id,
                        element);
            }
            try {
                SecretName.parse(name);
            } catch (SecretsProviderException e) {
                throw new BpmnParseException(e.getMessage(), element);
            }
        }
        for (Element child : element.elements()) {
            check(child, inInputParameter || parameter, connector, id);
        }
    }

    private static BpmnParseException refusal(String place, String id, Element element) {
        return new BpmnParseException(
                "secret(...) is not allowed in " + place + (id == null ? "" : " (element '" + id + "')")
                        + ": write ${secret('<name>')} as the whole value of an input parameter of the activity that"
                        + " needs the secret, and refer to that variable elsewhere",
                element);
    }
}
