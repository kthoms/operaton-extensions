/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.transform;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.util.function.Consumer;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParserFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.xml.sax.EntityResolver;
import org.xml.sax.ErrorHandler;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.XMLFilterImpl;

/**
 * The XML parsers of the extension, configured against XML external entity (XXE) attacks and entity expansion: the
 * JDK's own parsers (never one that happens to be on the class path), secure processing on, DOCTYPE declarations
 * rejected (so there are no entities to expand and no external DTD to load), external entities and external DTDs and
 * schemas off, XInclude off, and a resolver that refuses every external resource. A feature the parser does not
 * support fails the call instead of being skipped. Stateless.
 */
final class XmlSupport {

    private static final Logger LOG = LoggerFactory.getLogger(XmlSupport.class);

    private static final String DISALLOW_DOCTYPE = "http://apache.org/xml/features/disallow-doctype-decl";
    private static final String EXTERNAL_GENERAL = "http://xml.org/sax/features/external-general-entities";
    private static final String EXTERNAL_PARAMETER = "http://xml.org/sax/features/external-parameter-entities";
    private static final String LOAD_EXTERNAL_DTD = "http://apache.org/xml/features/nonvalidating/load-external-dtd";

    private static final int MAX_MESSAGE = 200;

    private static final ErrorHandler STRICT = new ErrorHandler() {
        @Override
        public void warning(SAXParseException e) {
            LOG.debug("XML warning at line {}, column {}: {}", e.getLineNumber(), e.getColumnNumber(), e.getMessage());
        }

        @Override
        public void error(SAXParseException e) throws SAXException {
            throw e;
        }

        @Override
        public void fatalError(SAXParseException e) throws SAXException {
            throw e;
        }
    };

    private static final EntityResolver REFUSE_EXTERNAL = (publicId, systemId) -> {
        throw new SAXException("External entities and DTDs are not allowed");
    };

    /**
     * Wraps a parser so that the processors (XSLTC replaces the error handler and the entity resolver of a reader it
     * is given, and reports a parse error without its position) cannot weaken it: external entities are always
     * refused, every error is told to the sink with its position before it is passed on, and an error nobody handles
     * is thrown.
     */
    private static final class Guard extends XMLFilterImpl {

        private final Consumer<SAXParseException> sink;

        Guard(XMLReader parent, Consumer<SAXParseException> sink) {
            super(parent);
            this.sink = sink;
        }

        @Override
        public InputSource resolveEntity(String publicId, String systemId) throws SAXException {
            throw new SAXException("External entities and DTDs are not allowed");
        }

        @Override
        public void warning(SAXParseException e) {
            LOG.debug("XML warning at line {}, column {}: {}", e.getLineNumber(), e.getColumnNumber(), e.getMessage());
        }

        @Override
        public void error(SAXParseException e) throws SAXException {
            sink.accept(e);
            throw e;
        }

        @Override
        public void fatalError(SAXParseException e) throws SAXException {
            sink.accept(e);
            throw e;
        }
    }

    private XmlSupport() {}

    /**
     * A secure, namespace-aware SAX reader that throws on every error.
     *
     * @param sink told about each error before it is thrown, for processors that report their own message instead
     */
    static XMLReader reader(Consumer<SAXParseException> sink) {
        try {
            SAXParserFactory factory = SAXParserFactory.newDefaultNSInstance();
            factory.setNamespaceAware(true);
            factory.setXIncludeAware(false);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature(DISALLOW_DOCTYPE, true);
            factory.setFeature(EXTERNAL_GENERAL, false);
            factory.setFeature(EXTERNAL_PARAMETER, false);
            factory.setFeature(LOAD_EXTERNAL_DTD, false);
            return new Guard(factory.newSAXParser().getXMLReader(), sink);
        } catch (ParserConfigurationException | SAXException e) {
            throw new IllegalStateException("The JDK XML parser cannot be configured securely", e);
        }
    }

    /**
     * A SAX source of the text or bytes of an XML document.
     *
     * @param xml a {@code String} (read as characters, whatever its XML declaration says) or a {@code byte[]} (the
     *     encoding is detected)
     */
    static javax.xml.transform.sax.SAXSource saxSource(Object xml, Consumer<SAXParseException> sink) {
        return new javax.xml.transform.sax.SAXSource(reader(sink), inputSource(xml));
    }

    /** Parses a document into a DOM tree, securely. */
    static Document parse(Object xml, String what) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newDefaultNSInstance();
            factory.setNamespaceAware(true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature(DISALLOW_DOCTYPE, true);
            factory.setFeature(EXTERNAL_GENERAL, false);
            factory.setFeature(EXTERNAL_PARAMETER, false);
            factory.setFeature(LOAD_EXTERNAL_DTD, false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            DocumentBuilder builder = factory.newDocumentBuilder();
            builder.setEntityResolver(REFUSE_EXTERNAL);
            builder.setErrorHandler(STRICT);
            return builder.parse(inputSource(xml));
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException("The JDK XML parser cannot be configured securely", e);
        } catch (SAXException e) {
            throw invalid(e, what);
        } catch (java.io.IOException e) {
            throw DataTransformException.libraryFailure("%s cannot be read".formatted(what), e);
        }
    }

    private static InputSource inputSource(Object xml) {
        return xml instanceof byte[] bytes
                ? new InputSource(new ByteArrayInputStream(bytes))
                : new InputSource(new StringReader((String) xml));
    }

    /**
     * The failure for a document that does not parse: position and the parser's message, no document content.
     *
     * @param what what was parsed, for the message ({@code The input})
     */
    private static DataTransformException invalid(SAXException e, String what) {
        String where = e instanceof SAXParseException parse && parse.getLineNumber() > 0
                ? " (line %d, column %d)".formatted(parse.getLineNumber(), parse.getColumnNumber())
                : "";
        return DataTransformException.libraryFailure(
                "%s is not acceptable XML%s: %s".formatted(what, where, shorten(e.getMessage())), e);
    }

    static String shorten(String message) {
        if (message == null) {
            return "no message";
        }
        String single = message.replaceAll("\\s+", " ").trim();
        return single.length() <= MAX_MESSAGE ? single : single.substring(0, MAX_MESSAGE) + "...";
    }
}
