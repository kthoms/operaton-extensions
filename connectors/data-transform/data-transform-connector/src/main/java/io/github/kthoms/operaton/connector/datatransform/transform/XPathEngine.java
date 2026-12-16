/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.transform;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import javax.xml.XMLConstants;
import javax.xml.namespace.NamespaceContext;
import javax.xml.namespace.QName;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathExpression;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;
import javax.xml.xpath.XPathFactoryConfigurationException;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * XPath 1.0 with the JDK's processor and secure processing (extension functions off), on a DOM tree parsed securely.
 * Stateless: a processor is created per call.
 */
final class XPathEngine {

    private final Settings settings;

    XPathEngine(Settings settings) {
        this.settings = settings;
    }

    Result evaluate(
            String expression,
            Object input,
            XPathResultType type,
            Map<String, String> namespaces,
            Map<String, Object> bindings,
            Deadline deadline) {
        Document document = XmlSupport.parse(input, "The input");
        deadline.check();
        XPathExpression compiled = compile(expression, namespaces, bindings);
        try {
            Result result = switch (type) {
                case STRING ->
                    selectsNothing(compiled, document)
                            ? Result.notFound()
                            : string((String) compiled.evaluate(document, XPathConstants.STRING));
                case NUMBER -> number((Double) compiled.evaluate(document, XPathConstants.NUMBER));
                case BOOLEAN -> new Result((Boolean) compiled.evaluate(document, XPathConstants.BOOLEAN), true, 1);
                case NODESET -> nodes(document, (NodeList) compiled.evaluate(document, XPathConstants.NODESET));
            };
            deadline.check();
            return result;
        } catch (XPathExpressionException e) {
            DataTransformException inner = LimitIOException.find(e);
            if (inner != null) {
                throw inner;
            }
            throw DataTransformException.libraryFailure(
                    "The XPath expression failed: %s".formatted(XmlSupport.shorten(e.getMessage())), e);
        }
    }

    private XPathExpression compile(String expression, Map<String, String> namespaces, Map<String, Object> bindings) {
        try {
            XPathFactory factory = XPathFactory.newDefaultInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            XPath xpath = factory.newXPath();
            xpath.setNamespaceContext(new Namespaces(namespaces));
            xpath.setXPathVariableResolver(name -> variable(name, bindings));
            return xpath.compile(expression);
        } catch (XPathFactoryConfigurationException e) {
            throw new IllegalStateException("The JDK XPath processor cannot be configured securely", e);
        } catch (XPathExpressionException e) {
            throw DataTransformException.libraryFailure(
                    "The XPath expression is invalid: %s".formatted(XmlSupport.shorten(e.getMessage())), e);
        }
    }

    private static Object variable(QName name, Map<String, Object> bindings) {
        if (!bindings.containsKey(name.getLocalPart())
                || !name.getNamespaceURI().isEmpty()) {
            throw new DataTransformException("The XPath expression uses the variable '$%s', which has no binding"
                    .formatted(name.getLocalPart()));
        }
        Object value = bindings.get(name.getLocalPart());
        if (value instanceof CharSequence text) {
            return text.toString();
        }
        if (value instanceof Boolean) {
            return value;
        }
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        throw new DataTransformException(
                "The binding '%s' for the XPath expression must be a string, a number or a boolean, got %s"
                        .formatted(
                                name.getLocalPart(),
                                value == null ? "null" : value.getClass().getName()));
    }

    /**
     * Whether the expression is a location path that selects no node: then there is no string to return (XPath would
     * return an empty one, which the caller could not tell from a node whose text is empty). An expression that does
     * not evaluate to a node set (concat(), count(), a literal) cannot select nothing; probing it as a node set fails,
     * and the failure is ignored because the evaluation that follows reports any real error.
     */
    private static boolean selectsNothing(XPathExpression compiled, Document document) {
        try {
            return ((NodeList) compiled.evaluate(document, XPathConstants.NODESET)).getLength() == 0;
        } catch (XPathExpressionException e) {
            return false;
        }
    }

    private Result string(String value) {
        long bytes = utf8(value);
        if (bytes > settings.maxOutputBytes()) {
            throw tooLarge();
        }
        return new Result(value, true, bytes);
    }

    private static Result number(Double value) {
        if (value.isNaN() || value.isInfinite()) {
            throw new DataTransformException(
                    "The XPath expression does not evaluate to a number (the result is NaN or infinite)");
        }
        Object number = value == Math.rint(value) && Math.abs(value) < 9_007_199_254_740_992d
                ? (Object) value.longValue()
                : (Object) value;
        return new Result(number, true, String.valueOf(number).length());
    }

    private Result nodes(Document document, NodeList nodes) {
        if (nodes.getLength() == 0) {
            return Result.notFound();
        }
        List<String> values = new ArrayList<>(nodes.getLength());
        long bytes = 0;
        for (int i = 0; i < nodes.getLength(); i++) {
            Node node = nodes.item(i);
            Node target = node.getNodeType() == Node.DOCUMENT_NODE ? document.getDocumentElement() : node;
            String text = target.getTextContent();
            String value = text == null ? "" : text;
            bytes += utf8(value);
            if (bytes > settings.maxOutputBytes()) {
                throw tooLarge();
            }
            values.add(value);
        }
        return new Result(values, true, bytes);
    }

    private DataTransformException tooLarge() {
        return new DataTransformException(
                "The result is larger than the limit of %d bytes (maxOutputSize)".formatted(settings.maxOutputBytes()));
    }

    private static long utf8(String text) {
        long bytes = 0;
        for (int i = 0; i < text.length(); i++) {
            bytes += BoundedWriter.utf8Length(text.charAt(i));
        }
        return bytes;
    }

    /** The prefixes of the call; the XML namespace and the XML attribute namespace are built in. */
    private static final class Namespaces implements NamespaceContext {

        private final Map<String, String> prefixes;

        Namespaces(Map<String, String> prefixes) {
            this.prefixes = prefixes;
        }

        @Override
        public String getNamespaceURI(String prefix) {
            if (prefix == null) {
                throw new IllegalArgumentException("prefix is null");
            }
            if (prefix.equals(XMLConstants.XML_NS_PREFIX)) {
                return XMLConstants.XML_NS_URI;
            }
            if (prefix.equals(XMLConstants.XMLNS_ATTRIBUTE)) {
                return XMLConstants.XMLNS_ATTRIBUTE_NS_URI;
            }
            String uri = prefixes.get(prefix);
            return uri == null ? XMLConstants.NULL_NS_URI : uri;
        }

        @Override
        public String getPrefix(String namespaceUri) {
            Iterator<String> all = getPrefixes(namespaceUri);
            return all.hasNext() ? all.next() : null;
        }

        @Override
        public Iterator<String> getPrefixes(String namespaceUri) {
            return prefixes.entrySet().stream()
                    .filter(entry -> entry.getValue().equals(namespaceUri))
                    .map(Map.Entry::getKey)
                    .iterator();
        }
    }
}
