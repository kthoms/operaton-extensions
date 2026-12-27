/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.internal;

import io.github.kthoms.operaton.connector.webdav.WebdavConnectorException;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.xml.XMLConstants;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/**
 * Reads a WebDAV {@code multistatus} answer (RFC 4918, section 14.16). The parser is hardened
 * against hostile answers: DTDs and external entities are never processed (a document with a
 * DOCTYPE is refused), nothing is fetched, and the element nesting is limited. Failures name the
 * problem, never the content of the answer. Not API.
 */
public final class MultiStatusParser {

    private static final String DAV = "DAV:";

    private MultiStatusParser() {}

    /**
     * One {@code response} element.
     *
     * @param href the {@code href} as sent by the server (still percent-encoded)
     * @param status the status of the response element itself ({@code 0} if it has none, as for a
     *     listing, where the status is per {@code propstat})
     * @param props the DAV properties the server returned with a 2xx {@code propstat}, by local
     *     name ({@code getcontentlength}, {@code getlastmodified}, {@code getetag}, {@code
     *     getcontenttype}), as text
     * @param collection whether {@code resourcetype} contains {@code collection}
     */
    public record DavResponse(String href, int status, Map<String, String> props, boolean collection) {}

    /**
     * Parses a multistatus document.
     *
     * @param xml the answer, at most as large as the server's {@code max-response-bytes}
     * @param maxDepth the deepest element nesting accepted; the root element is level 1
     * @throws WebdavConnectorException when the document is not a well-formed multistatus, has a
     *     DOCTYPE, or is nested deeper than {@code maxDepth}
     */
    public static List<DavResponse> parse(byte[] xml, int maxDepth) {
        XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false);
        factory.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true);
        setIfSupported(factory, XMLConstants.ACCESS_EXTERNAL_DTD, "");
        setIfSupported(factory, XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        if (containsDoctype(xml)) {
            throw new WebdavConnectorException("The server's answer has a DOCTYPE, which is refused");
        }
        try {
            XMLStreamReader reader = factory.createXMLStreamReader(new ByteArrayInputStream(xml));
            try {
                checkEncoding(reader);
                return read(reader, maxDepth);
            } finally {
                reader.close();
            }
        } catch (XMLStreamException e) {
            // the parser's message can quote the answer: only its class and stack trace are kept as the cause
            throw new WebdavConnectorException("The server's answer is not well-formed XML", new RedactedCause(e));
        }
    }

    /** Only ASCII-compatible encodings are read, so that the DOCTYPE check above sees every byte. */
    private static void checkEncoding(XMLStreamReader reader) {
        String encoding = reader.getEncoding();
        if (encoding != null) {
            String name = encoding.toUpperCase(Locale.ROOT);
            if (!(name.equals("UTF-8")
                    || name.equals("UTF8")
                    || name.equals("US-ASCII")
                    || name.equals("ISO-8859-1"))) {
                throw new WebdavConnectorException("The server's answer is not encoded in UTF-8");
            }
        }
    }

    private static boolean containsDoctype(byte[] xml) {
        byte[] marker = "<!DOCTYPE".getBytes(StandardCharsets.US_ASCII);
        for (int i = 0; i + marker.length <= xml.length; i++) {
            int j = 0;
            while (j < marker.length && xml[i + j] == marker[j]) {
                j++;
            }
            if (j == marker.length) {
                return true;
            }
        }
        return false;
    }

    private static void setIfSupported(XMLInputFactory factory, String property, Object value) {
        if (factory.isPropertySupported(property)) {
            factory.setProperty(property, value);
        }
    }

    private static List<DavResponse> read(XMLStreamReader reader, int maxDepth) throws XMLStreamException {
        List<DavResponse> responses = new ArrayList<>();
        Deque<String> path = new ArrayDeque<>();
        String href = null;
        int status = 0;
        Map<String, String> props = null;
        boolean collection = false;
        Map<String, String> propstatProps = null;
        boolean propstatOk = false;
        boolean sawRoot = false;
        while (reader.hasNext()) {
            int event = reader.next();
            if (event == XMLStreamConstants.DTD || event == XMLStreamConstants.ENTITY_REFERENCE) {
                throw new WebdavConnectorException("The server's answer has a DOCTYPE or an entity, which is refused");
            }
            if (event == XMLStreamConstants.START_ELEMENT) {
                if (path.size() + 1 > maxDepth) {
                    throw new WebdavConnectorException(
                            "The server's answer is nested deeper than max-xml-depth (" + maxDepth + ")");
                }
                String name = DAV.equals(reader.getNamespaceURI()) ? reader.getLocalName() : "{other}";
                String joined = String.join("/", reverse(path)) + (path.isEmpty() ? "" : "/") + name;
                if (!sawRoot) {
                    sawRoot = true;
                    if (!joined.equals("multistatus")) {
                        throw new WebdavConnectorException("The server's answer is not a WebDAV multistatus");
                    }
                }
                path.push(name);
                switch (joined) {
                    case "multistatus/response" -> {
                        href = null;
                        status = 0;
                        props = new HashMap<>();
                        collection = false;
                    }
                    case "multistatus/response/href" -> {
                        href = leafText(reader, path);
                    }
                    case "multistatus/response/status" -> {
                        status = parseStatus(leafText(reader, path));
                    }
                    case "multistatus/response/propstat" -> {
                        propstatProps = new HashMap<>();
                        propstatOk = true;
                    }
                    case "multistatus/response/propstat/status" -> {
                        int code = parseStatus(leafText(reader, path));
                        propstatOk = code >= 200 && code < 300;
                    }
                    case "multistatus/response/propstat/prop/getcontentlength",
                            "multistatus/response/propstat/prop/getlastmodified",
                            "multistatus/response/propstat/prop/getetag",
                            "multistatus/response/propstat/prop/getcontenttype" -> {
                        if (propstatProps != null) {
                            propstatProps.put(name, leafText(reader, path).trim());
                        }
                    }
                    case "multistatus/response/propstat/prop/resourcetype/collection" -> {
                        if (propstatProps != null) {
                            propstatProps.put("{collection}", "true");
                        }
                    }
                    default -> {
                        // an element that is not needed; its children are still depth-checked
                    }
                }
            } else if (event == XMLStreamConstants.END_ELEMENT) {
                String closing = String.join("/", reverse(path));
                path.pop();
                if (closing.equals("multistatus/response/propstat") && propstatProps != null) {
                    if (propstatOk) {
                        if ("true".equals(propstatProps.remove("{collection}"))) {
                            collection = true;
                        }
                        props.putAll(propstatProps);
                    }
                    propstatProps = null;
                } else if (closing.equals("multistatus/response")) {
                    if (href == null) {
                        throw new WebdavConnectorException("A response of the server's answer has no href");
                    }
                    responses.add(new DavResponse(href, status, Map.copyOf(props), collection));
                }
            }
        }
        if (!sawRoot) {
            throw new WebdavConnectorException("The server's answer is empty");
        }
        return responses;
    }

    /** The text of the current leaf element, which {@code getElementText} consumes through its end tag. */
    private static String leafText(XMLStreamReader reader, Deque<String> path) throws XMLStreamException {
        String text = reader.getElementText();
        // getElementText consumed the END_ELEMENT: keep the path in step
        path.pop();
        return text;
    }

    private static List<String> reverse(Deque<String> path) {
        List<String> names = new ArrayList<>(path);
        Collections.reverse(names);
        return names;
    }

    /** The code of a status line such as {@code HTTP/1.1 200 OK}. */
    static int parseStatus(String line) {
        String[] parts = line.trim().split("\\s+");
        if (parts.length < 2 || !parts[0].startsWith("HTTP/")) {
            throw new WebdavConnectorException("The server's answer has a status line that cannot be read");
        }
        try {
            int code = Integer.parseInt(parts[1]);
            if (code < 100 || code > 599) {
                throw new NumberFormatException();
            }
            return code;
        } catch (NumberFormatException e) {
            throw new WebdavConnectorException("The server's answer has a status line that cannot be read");
        }
    }
}
