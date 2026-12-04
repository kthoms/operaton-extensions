/*
 * Ported from https://github.com/camunda-community-hub/camunda-platform-7-mockito (Apache-2.0)
 * Original authors: Jan Galinski, Holisticon AG, and the camunda-platform-7-mockito contributors
 * Modifications Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.plugin.mockitohelpers.internal;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * Finds every {@code delegateExpression} of a BPMN model: on execution listeners, task listeners and on
 * every other element that carries the attribute (service, send and business rule tasks, message event
 * definitions). Attributes of the Operaton namespace and of the legacy Camunda namespace are read.
 *
 * <p>Not API.
 */
public final class DelegateExpressionParser {

    /** What a delegate expression refers to. */
    public enum Kind {
        EXECUTION_LISTENER,
        TASK_LISTENER,
        JAVA_DELEGATE
    }

    /**
     * @param kind what the expression refers to
     * @param name the bean name in the expression
     */
    public record Reference(Kind kind, String name) {}

    private static final String[] NAMESPACES = {
        "http://operaton.org/schema/1.0/bpmn", "http://camunda.org/schema/1.0/bpmn"
    };
    private static final String ATTRIBUTE = "delegateExpression";
    private static final Pattern EXPRESSION = Pattern.compile("^\\s*[#$]\\{\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*}\\s*$");

    private DelegateExpressionParser() {}

    /**
     * @param bpmn the BPMN resource
     * @return all references in document order, one entry per occurrence
     * @throws IllegalArgumentException if the resource is not readable BPMN XML, or a delegate expression
     *     is not of the form {@code ${beanName}}
     */
    public static List<Reference> parse(URL bpmn) {
        Document document = read(bpmn);
        List<Reference> references = new ArrayList<>();
        collect(document.getDocumentElement(), bpmn, references);
        return references;
    }

    private static void collect(Element element, URL source, List<Reference> references) {
        String expression = delegateExpressionOf(element);
        if (expression != null) {
            references.add(new Reference(kindOf(element), nameOf(expression, element, source)));
        }
        NodeList children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child instanceof Element childElement) {
                collect(childElement, source, references);
            }
        }
    }

    private static String delegateExpressionOf(Element element) {
        for (String namespace : NAMESPACES) {
            // on elements of the Operaton namespace (listeners) the attribute has no prefix; on BPMN
            // elements (service task, message event definition) it is qualified
            if (namespace.equals(element.getNamespaceURI()) && element.hasAttributeNS(null, ATTRIBUTE)) {
                return element.getAttributeNS(null, ATTRIBUTE);
            }
            if (element.hasAttributeNS(namespace, ATTRIBUTE)) {
                return element.getAttributeNS(namespace, ATTRIBUTE);
            }
        }
        return null;
    }

    private static Kind kindOf(Element element) {
        return switch (element.getLocalName()) {
            case "executionListener" -> Kind.EXECUTION_LISTENER;
            case "taskListener" -> Kind.TASK_LISTENER;
            default -> Kind.JAVA_DELEGATE;
        };
    }

    private static String nameOf(String expression, Element element, URL source) {
        Matcher matcher = EXPRESSION.matcher(expression);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("delegateExpression '" + expression + "' of <" + element.getLocalName()
                    + (element.hasAttribute("id") ? " id=\"" + element.getAttribute("id") + "\"" : "") + "> in "
                    + source + " is not of the form ${beanName}; register that mock by hand");
        }
        return matcher.group(1);
    }

    private static Document read(URL bpmn) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            try (InputStream in = bpmn.openStream()) {
                return factory.newDocumentBuilder().parse(in);
            }
        } catch (ParserConfigurationException | SAXException | IOException e) {
            throw new IllegalArgumentException("cannot read BPMN resource " + bpmn, e);
        }
    }
}
