/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.message;

import io.xlate.edi.schema.EDISchemaException;
import io.xlate.edi.schema.Schema;
import io.xlate.edi.schema.SchemaFactory;
import java.io.ByteArrayInputStream;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/**
 * Loads a StAEDI schema document (namespace {@code http://xlate.io/EDISchema/v4}). StAEDI reads it with the JDK's
 * default XML parser, which resolves entities and the schema's {@code include} element reads any URL. This loader first
 * scans the document with a hardened parser (no DTD, no entities) and refuses a {@code DOCTYPE}, an entity reference
 * and an {@code include}, so a schema that comes from a process variable cannot read files or call out.
 */
final class SchemaLoader {

    private static final String NAMESPACE = "http://xlate.io/EDISchema/v4";

    private SchemaLoader() {}

    /**
     * @throws EdiOperationException when the schema is hostile, not well-formed or not a StAEDI v4 schema
     */
    static Schema load(byte[] xml) {
        scan(xml);
        try {
            return SchemaFactory.newFactory().createSchema(new ByteArrayInputStream(xml));
        } catch (EDISchemaException e) {
            throw new EdiOperationException(
                    "The schema is not a valid StAEDI schema (%s)"
                            .formatted(e.getClass().getSimpleName()),
                    e);
        } catch (RuntimeException e) {
            throw new EdiOperationException(
                    "The schema cannot be loaded (%s)".formatted(e.getClass().getSimpleName()), e);
        }
    }

    private static void scan(byte[] xml) {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false);
        boolean root = true;
        try {
            XMLStreamReader reader = factory.createXMLStreamReader(new ByteArrayInputStream(xml));
            try {
                while (reader.hasNext()) {
                    int event = reader.next();
                    if (event == XMLStreamConstants.DTD || event == XMLStreamConstants.ENTITY_REFERENCE) {
                        throw new EdiOperationException(
                                "The schema contains a DOCTYPE or an entity reference; DTDs are not accepted");
                    }
                    if (event == XMLStreamConstants.START_ELEMENT) {
                        if (root) {
                            root = false;
                            if (!"schema".equals(reader.getLocalName())
                                    || !NAMESPACE.equals(reader.getNamespaceURI())) {
                                throw new EdiOperationException(
                                        "The schema document element must be {%s}schema".formatted(NAMESPACE));
                            }
                        } else if ("include".equals(reader.getLocalName())) {
                            throw new EdiOperationException(
                                    "The schema uses 'include'; every type must be in the one schema document");
                        }
                    }
                }
            } finally {
                reader.close();
            }
        } catch (XMLStreamException e) {
            throw new EdiOperationException(
                    "The schema is not well-formed XML (%s)"
                            .formatted(e.getClass().getSimpleName()),
                    e);
        }
    }
}
