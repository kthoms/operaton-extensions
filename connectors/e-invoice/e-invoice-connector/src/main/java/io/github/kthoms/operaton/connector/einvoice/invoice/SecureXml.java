/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Set;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

/**
 * Hardened parse of an incoming invoice XML, run on every document before anything else sees it: the JDK's own StAX
 * and DOM parsers (never one found on the class path), no DTD at all (a {@code DOCTYPE} is rejected, which closes
 * external entities and every entity expansion attack), no external access, no XInclude, and caps on the size, the
 * nesting depth, the number of elements and the number of invoice lines. Only the DOM of a document that passed is
 * used; the Mustang library, which does not harden its own parser against every case, receives XML this class wrote
 * or checked, never raw input.
 */
final class SecureXml {

    private static final Logger LOG = LoggerFactory.getLogger(SecureXml.class);

    private static final Set<String> LINE_ELEMENTS =
            Set.of("IncludedSupplyChainTradeLineItem", "InvoiceLine", "CreditNoteLine");

    /**
     * Replaces the default handler of the JDK parser, which prints every error to the standard error stream (with the
     * line of the document) and carries on: a warning is ignored, an error stops the parse.
     */
    static final ErrorHandler STRICT = new ErrorHandler() {
        @Override
        public void warning(SAXParseException exception) {
            // a warning of the parser changes nothing about the document
        }

        @Override
        public void error(SAXParseException exception) throws SAXException {
            throw exception;
        }

        @Override
        public void fatalError(SAXParseException exception) throws SAXException {
            throw exception;
        }
    };

    private SecureXml() {}

    /**
     * Parses a document.
     *
     * @param bytes the XML; its size is checked here against {@code settings.maxDocumentBytes()}
     * @throws EInvoiceDataException for a document over a limit, with a DTD or not well-formed
     */
    static Document parse(byte[] bytes, Settings settings) {
        if (bytes.length > settings.maxDocumentBytes()) {
            throw new EInvoiceDataException("The document is larger than the limit of %d bytes (maxDocumentBytes)"
                    .formatted(settings.maxDocumentBytes()));
        }
        scan(bytes, settings);
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newDefaultInstance();
            factory.setNamespaceAware(true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            DocumentBuilder builder = factory.newDocumentBuilder();
            builder.setErrorHandler(STRICT);
            return builder.parse(new ByteArrayInputStream(bytes));
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException("The JDK XML parser cannot be configured securely", e);
        } catch (SAXException | IOException e) {
            throw EInvoiceDataException.libraryFailure("The document is not well-formed XML", e);
        }
    }

    private static void scan(byte[] bytes, Settings settings) {
        // newDefaultFactory: the JDK implementation, whatever other StAX parsers the application brings
        XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false);
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");

        int depth = 0;
        int elements = 0;
        int lines = 0;
        XMLStreamReader reader = null;
        try {
            reader = factory.createXMLStreamReader(new ByteArrayInputStream(bytes));
            while (reader.hasNext()) {
                EInvoiceService.checkInterrupted();
                int event = reader.next();
                switch (event) {
                    case XMLStreamConstants.DTD ->
                        throw new EInvoiceDataException(
                                "The document contains a DOCTYPE declaration; DTDs are not accepted");
                    case XMLStreamConstants.ENTITY_REFERENCE ->
                        throw new EInvoiceDataException("The document contains an entity reference");
                    case XMLStreamConstants.START_ELEMENT -> {
                        depth++;
                        elements++;
                        if (depth > settings.maxXmlDepth()) {
                            throw new EInvoiceDataException(
                                    "The document nests deeper than the limit of %d levels (maxXmlDepth)"
                                            .formatted(settings.maxXmlDepth()));
                        }
                        if (elements > settings.maxXmlElements()) {
                            throw new EInvoiceDataException(
                                    "The document has more elements than the limit of %d (maxXmlElements)"
                                            .formatted(settings.maxXmlElements()));
                        }
                        if (LINE_ELEMENTS.contains(reader.getLocalName()) && ++lines > settings.maxLines()) {
                            throw new EInvoiceDataException(
                                    "The document has more invoice lines than the limit of %d (maxLines)"
                                            .formatted(settings.maxLines()));
                        }
                    }
                    case XMLStreamConstants.END_ELEMENT -> depth--;
                    default -> {
                        // text, comments, processing instructions: nothing to check
                    }
                }
            }
        } catch (XMLStreamException e) {
            throw EInvoiceDataException.libraryFailure("The document is not well-formed XML", e);
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (XMLStreamException e) {
                    // closing a reader over a byte array cannot lose data; the scan result is already decided
                    LOG.debug("closing the XML reader failed", e);
                }
            }
        }
    }
}
