/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import java.util.ArrayList;
import java.util.List;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/** Namespace-agnostic navigation of a DOM by local element names: the same code reads CII and UBL. Stateless. */
final class Dom {

    private Dom() {}

    /** The direct child elements of {@code parent} with this local name. */
    static List<Element> children(Node parent, String name) {
        List<Element> result = new ArrayList<>();
        if (parent == null) {
            return result;
        }
        for (Node child = parent.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element element && name.equals(element.getLocalName())) {
                result.add(element);
            }
        }
        return result;
    }

    /** The first element along the path of local names, or {@code null} when any step is absent. */
    static Element first(Node parent, String... path) {
        Node current = parent;
        for (String name : path) {
            if (current == null) {
                return null;
            }
            Element next = null;
            for (Node child = current.getFirstChild(); child != null; child = child.getNextSibling()) {
                if (child instanceof Element element && name.equals(element.getLocalName())) {
                    next = element;
                    break;
                }
            }
            current = next;
        }
        return (Element) current;
    }

    /** All elements at the end of the path; a path step with several matches is followed through each. */
    static List<Element> all(Node parent, String... path) {
        List<Node> current = new ArrayList<>();
        current.add(parent);
        for (String name : path) {
            List<Node> next = new ArrayList<>();
            for (Node node : current) {
                next.addAll(children(node, name));
            }
            current = next;
        }
        List<Element> result = new ArrayList<>();
        for (Node node : current) {
            if (node != parent && node instanceof Element element) {
                result.add(element);
            }
        }
        return result;
    }

    /** The trimmed text of the element at the path; {@code null} when absent or blank. */
    static String text(Node parent, String... path) {
        Element element = first(parent, path);
        if (element == null) {
            return null;
        }
        String text = element.getTextContent();
        if (text == null || text.isBlank()) {
            return null;
        }
        return text.strip();
    }

    /** The value of an attribute of {@code element}; {@code null} when absent or blank. */
    static String attribute(Element element, String name) {
        if (element == null || !element.hasAttribute(name)) {
            return null;
        }
        String value = element.getAttribute(name);
        return value.isBlank() ? null : value.strip();
    }
}
