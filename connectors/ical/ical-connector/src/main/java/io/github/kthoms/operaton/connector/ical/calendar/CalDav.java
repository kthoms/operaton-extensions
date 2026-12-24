/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.calendar;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

/**
 * The XML of a CalDAV calendar-query REPORT (RFC 4791, section 7.8): the request body with a time-range filter on
 * VEVENT, and the reading of the multistatus answer (RFC 4918, section 13) into the calendar data it carries. The XML
 * parser accepts no DTD, so no external entity and no entity expansion exists, and no more than {@link #MAX_DEPTH}
 * element levels. Stateless and thread-safe.
 */
final class CalDav {

    private static final Logger LOG = LoggerFactory.getLogger(CalDav.class);

    static final String DAV = "DAV:";
    /** The deepest element nesting accepted in a multistatus; a real answer is 6 levels deep. */
    static final int MAX_DEPTH = 64;

    static final String CALDAV = "urn:ietf:params:xml:ns:caldav";
    private static final DateTimeFormatter UTC_BASIC =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    private CalDav() {}

    /** The calendar-query body for the events that overlap {@code [from, to)}. */
    static String query(Instant from, Instant to) {
        return """
                <?xml version="1.0" encoding="utf-8"?>
                <C:calendar-query xmlns:D="DAV:" xmlns:C="urn:ietf:params:xml:ns:caldav">
                  <D:prop>
                    <D:getetag/>
                    <C:calendar-data/>
                  </D:prop>
                  <C:filter>
                    <C:comp-filter name="VCALENDAR">
                      <C:comp-filter name="VEVENT">
                        <C:time-range start="%s" end="%s"/>
                      </C:comp-filter>
                    </C:comp-filter>
                  </C:filter>
                </C:calendar-query>
                """.formatted(UTC_BASIC.format(from), UTC_BASIC.format(to));
    }

    /**
     * The {@code calendar-data} texts of the successful (status 200) properties of a multistatus answer, in order,
     * as UTF-8 bytes.
     *
     * @param maxResponses the most responses accepted
     * @throws IcalOperationException when the body is not a multistatus document, has a DTD, or has more than
     *     {@code maxResponses} responses
     */
    static List<byte[]> calendarData(byte[] body, int maxResponses) {
        Document document = parse(body);
        Element root = document.getDocumentElement();
        if (!is(root, DAV, "multistatus")) {
            throw new IcalOperationException("The answer of the CalDAV server is not a DAV multistatus document");
        }
        List<byte[]> result = new ArrayList<>();
        int responses = 0;
        for (Node child = root.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (!is(child, DAV, "response")) {
                continue;
            }
            if (++responses > maxResponses) {
                throw new IcalOperationException(
                        "The CalDAV answer has more than %d responses (maxEvents)".formatted(maxResponses));
            }
            for (Node propstat = child.getFirstChild(); propstat != null; propstat = propstat.getNextSibling()) {
                if (!is(propstat, DAV, "propstat") || !successful((Element) propstat)) {
                    continue;
                }
                for (Node prop = propstat.getFirstChild(); prop != null; prop = prop.getNextSibling()) {
                    if (!is(prop, DAV, "prop")) {
                        continue;
                    }
                    for (Node data = prop.getFirstChild(); data != null; data = data.getNextSibling()) {
                        if (is(data, CALDAV, "calendar-data")) {
                            String text = textOf((Element) data);
                            if (text == null || text.isBlank()) {
                                throw new IcalOperationException(
                                        "The CalDAV answer has an empty calendar-data for a resource with status 200");
                            }
                            result.add(text.getBytes(StandardCharsets.UTF_8));
                        }
                    }
                }
            }
        }
        return result;
    }

    private static boolean successful(Element propstat) {
        for (Node child = propstat.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (is(child, DAV, "status")) {
                String status = textOf((Element) child).trim();
                // "HTTP/1.1 200 OK"
                String[] parts = status.split("\\s+");
                return parts.length >= 2 && parts[1].equals("200");
            }
        }
        // a propstat without a status is malformed (RFC 4918, 14.22 requires it)
        throw new IcalOperationException("The answer of the CalDAV server has a propstat without a status");
    }

    /**
     * The text of an element that holds only text (a {@code calendar-data} or a {@code status}, RFC 4791 and RFC 4918);
     * an element child is refused, so no recursive text collection over hostile nesting can happen.
     */
    private static String textOf(Element element) {
        StringBuilder text = new StringBuilder();
        for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                throw new IcalOperationException(
                        "The answer of the CalDAV server has an element inside a %s element, which holds text only"
                                .formatted(element.getLocalName()));
            }
            if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                text.append(child.getNodeValue());
            }
        }
        return text.toString();
    }

    private static boolean is(Node node, String namespace, String localName) {
        return node.getNodeType() == Node.ELEMENT_NODE
                && namespace.equals(node.getNamespaceURI())
                && localName.equals(node.getLocalName());
    }

    private static Document parse(byte[] body) {
        DocumentBuilder builder;
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            // a multistatus is shallow (multistatus, response, propstat, prop, calendar-data); no recursion over
            // hostile nesting, in the parser or in the code that reads the tree
            factory.setAttribute("jdk.xml.maxElementDepth", MAX_DEPTH);
            builder = factory.newDocumentBuilder();
        } catch (ParserConfigurationException | IllegalArgumentException e) {
            throw new IllegalStateException("The XML parser of the JDK cannot be configured securely", e);
        }
        // the default handler prints to stderr and carries on after an error: every error fails the call
        builder.setErrorHandler(new ErrorHandler() {
            @Override
            public void warning(SAXParseException e) {
                // the message can quote the answer: position only
                LOG.warn(
                        "The XML parser warned about the CalDAV answer at line {}, column {} ({})",
                        e.getLineNumber(),
                        e.getColumnNumber(),
                        e.getClass().getSimpleName());
            }

            @Override
            public void error(SAXParseException e) throws SAXException {
                throw e;
            }

            @Override
            public void fatalError(SAXParseException e) throws SAXException {
                throw e;
            }
        });
        try {
            return builder.parse(new ByteArrayInputStream(body));
        } catch (SAXException | IOException e) {
            // the parser message can quote the answer: class only
            throw IcalOperationException.libraryFailure("The answer of the CalDAV server is not valid XML", e);
        }
    }
}
