/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.message;

import java.io.ByteArrayInputStream;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import javax.xml.XMLConstants;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Hardened pre-parse of an incoming XML message, run on every statement before the message model sees it: the JDK's own
 * StAX parser (never one found on the class path), no DTD at all (a {@code DOCTYPE} is rejected, which closes external
 * entities and every entity expansion attack), no external access, and caps on the size, the nesting depth and the
 * number of elements, and on the number of {@code Ntry} and {@code TxDtls} elements (each is at least one entry of the
 * result, so a count over {@code maxEntries} is refused before the model allocates anything for it). Only a message that passed is decoded to text and handed to the message model, so the model's
 * own XML handling never meets a hostile document.
 */
final class SecureXml {

    private static final Logger LOG = LoggerFactory.getLogger(SecureXml.class);

    /**
     * The outcome of a scan.
     *
     * @param text the message decoded to text
     * @param documentNamespace the namespace of the first {@code Document} element
     */
    record Scan(String text, String documentNamespace) {}

    private static final java.util.regex.Pattern XML_DECLARATION =
            java.util.regex.Pattern.compile("^\\s*<\\?xml[^>]*\\?>");

    private SecureXml() {}

    /**
     * Scans a message.
     *
     * @param bytes the message; its size is checked here against {@code settings.maxDocumentBytes()}
     * @throws Iso20022DataException for a document over a limit, with a DTD, not well-formed or without a
     *     {@code Document} element
     */
    static Scan scan(byte[] bytes, Settings settings) {
        if (bytes.length > settings.maxDocumentBytes()) {
            throw new Iso20022DataException("The message is larger than the limit of %d bytes (maxDocumentBytes)"
                    .formatted(settings.maxDocumentBytes()));
        }
        // newDefaultFactory: the JDK implementation, whatever other StAX parsers the application brings
        XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false);
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        factory.setProperty(XMLInputFactory.IS_COALESCING, false);

        String namespace = null;
        Charset charset = StandardCharsets.UTF_8;
        int depth = 0;
        int elements = 0;
        int entryElements = 0;
        int transactionElements = 0;
        XMLStreamReader reader = null;
        try {
            reader = factory.createXMLStreamReader(new ByteArrayInputStream(bytes));
            // the encoding the parser detected (byte order mark, declaration); only known before the end of the input
            String encoding = reader.getEncoding();
            if (encoding != null) {
                charset = charset(encoding);
            }
            while (reader.hasNext()) {
                int event = reader.next();
                switch (event) {
                    case XMLStreamConstants.DTD ->
                        throw new Iso20022DataException(
                                "The message contains a DOCTYPE declaration; DTDs are not accepted");
                    case XMLStreamConstants.ENTITY_REFERENCE ->
                        throw new Iso20022DataException("The message contains an entity reference");
                    case XMLStreamConstants.START_ELEMENT -> {
                        depth++;
                        elements++;
                        if (depth > settings.maxXmlDepth()) {
                            throw new Iso20022DataException(
                                    "The message nests deeper than the limit of %d levels (maxXmlDepth)"
                                            .formatted(settings.maxXmlDepth()));
                        }
                        if (elements > settings.maxXmlElements()) {
                            throw new Iso20022DataException(
                                    "The message has more elements than the limit of %d (maxXmlElements)"
                                            .formatted(settings.maxXmlElements()));
                        }
                        String name = reader.getLocalName();
                        if ("Ntry".equals(name) && ++entryElements > settings.maxEntries()) {
                            throw tooManyEntries("Ntry", settings);
                        }
                        if ("TxDtls".equals(name) && ++transactionElements > settings.maxEntries()) {
                            throw tooManyEntries("TxDtls", settings);
                        }
                        if (namespace == null && "Document".equals(name)) {
                            String uri = reader.getNamespaceURI();
                            namespace = uri == null ? "" : uri;
                        }
                    }
                    case XMLStreamConstants.END_ELEMENT -> depth--;
                    default -> {
                        // text, comments, processing instructions: nothing to check
                    }
                }
            }
        } catch (XMLStreamException e) {
            throw Iso20022DataException.libraryFailure("The message is not well-formed XML", e);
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
        if (namespace == null) {
            throw new Iso20022DataException("The message has no 'Document' element");
        }
        String text = new String(bytes, charset);
        if (!text.isEmpty() && text.charAt(0) == '\ufeff') {
            text = text.substring(1);
        }
        // the text is decoded already: a declared encoding would only mislead the message model
        text = XML_DECLARATION.matcher(text).replaceFirst("");
        return new Scan(text, namespace);
    }

    private static Iso20022DataException tooManyEntries(String element, Settings settings) {
        return new Iso20022DataException("The message has more %s elements than the limit of %d (maxEntries)"
                .formatted(element, settings.maxEntries()));
    }

    private static Charset charset(String name) {
        try {
            return Charset.forName(name);
        } catch (IllegalCharsetNameException | UnsupportedCharsetException e) {
            LOG.debug("unsupported encoding declared ({})", e.getClass().getName());
            throw new Iso20022DataException("The message declares an unsupported encoding");
        }
    }
}
