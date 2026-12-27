/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.core;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.finos.fluxnova.bpm.model.bpmn.Bpmn;
import org.finos.fluxnova.bpm.model.bpmn.BpmnModelInstance;
import org.finos.fluxnova.bpm.model.cmmn.Cmmn;
import org.finos.fluxnova.bpm.model.cmmn.CmmnModelInstance;
import org.finos.fluxnova.bpm.model.dmn.Dmn;
import org.finos.fluxnova.bpm.model.dmn.DmnModelInstance;
import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;

/**
 * Converts BPMN, CMMN and DMN model instances between Fluxnova 7's model API ({@code fluxnova-*-model}, on the class
 * path as released) and Operaton's, as an XML round trip: the model is written by one side and read by the other.
 *
 * <p>Towards Fluxnova 7, Operaton's extension namespaces ({@code http://operaton.org/schema/1.0/bpmn}, {@code /cmmn},
 * {@code /dmn}, which Operaton writes for {@code operaton:} attributes and elements) are rewritten to the namespaces
 * Fluxnova 7 reads ({@code http://camunda.org/schema/1.0/...}, unchanged from Camunda 7.24: Fluxnova kept the BPMN,
 * CMMN and DMN extension namespaces for file compatibility even though its Java model API is renamed) on the parsed
 * document: element and attribute names and {@code xmlns} declarations, never text or other attribute values. Towards
 * Operaton nothing is rewritten: Operaton reads the Camunda namespaces as they are.
 *
 * <p>Model instances are mutable, so they are registered with value semantics ({@link Bridge#registerValue}): each
 * conversion reads the model as it is now.
 */
public final class Models {

    /** The Camunda namespace Fluxnova 7 reads for an Operaton one, {@code null} for any other namespace and for none. */
    private static String fluxnovaFor(String namespace) {
        return namespace == null ? null : NAMESPACES.get(namespace);
    }

    private static final String OPERATON_SCHEMA = "http://operaton.org/schema/1.0/";
    private static final String CAMUNDA_SCHEMA = "http://camunda.org/schema/1.0/";
    private static final Map<String, String> NAMESPACES = Map.of(
            OPERATON_SCHEMA + "bpmn", CAMUNDA_SCHEMA + "bpmn",
            OPERATON_SCHEMA + "cmmn", CAMUNDA_SCHEMA + "cmmn",
            OPERATON_SCHEMA + "dmn", CAMUNDA_SCHEMA + "dmn");

    private Models() {}

    /** Registers the model conversions with {@link Bridge}, and the model element conversions ({@link ModelElements}). */
    static void registerAll() {
        Bridge.registerValue(
                BpmnModelInstance.class,
                org.operaton.bpm.model.bpmn.BpmnModelInstance.class,
                o -> toForeign((org.operaton.bpm.model.bpmn.BpmnModelInstance) o),
                f -> toOperaton((BpmnModelInstance) f));
        Bridge.registerValue(
                CmmnModelInstance.class,
                org.operaton.bpm.model.cmmn.CmmnModelInstance.class,
                o -> toForeign((org.operaton.bpm.model.cmmn.CmmnModelInstance) o),
                f -> toOperaton((CmmnModelInstance) f));
        Bridge.registerValue(
                DmnModelInstance.class,
                org.operaton.bpm.model.dmn.DmnModelInstance.class,
                o -> toForeign((org.operaton.bpm.model.dmn.DmnModelInstance) o),
                f -> toOperaton((DmnModelInstance) f));
        ModelElements.registerAll();
    }

    /** Converts an Operaton BPMN model; {@code null} for {@code null}. */
    public static BpmnModelInstance toForeign(org.operaton.bpm.model.bpmn.BpmnModelInstance model) {
        if (model == null) {
            return null;
        }
        return Bpmn.readModelFromStream(
                stream(towardsFluxnova(org.operaton.bpm.model.bpmn.Bpmn.convertToString(model))));
    }

    /** Converts a Fluxnova 7 BPMN model; {@code null} for {@code null}. */
    public static org.operaton.bpm.model.bpmn.BpmnModelInstance toOperaton(BpmnModelInstance model) {
        if (model == null) {
            return null;
        }
        return org.operaton.bpm.model.bpmn.Bpmn.readModelFromStream(stream(Bpmn.convertToString(model)));
    }

    /** Converts an Operaton CMMN model; {@code null} for {@code null}. */
    public static CmmnModelInstance toForeign(org.operaton.bpm.model.cmmn.CmmnModelInstance model) {
        if (model == null) {
            return null;
        }
        return Cmmn.readModelFromStream(
                stream(towardsFluxnova(org.operaton.bpm.model.cmmn.Cmmn.convertToString(model))));
    }

    /** Converts a Fluxnova 7 CMMN model; {@code null} for {@code null}. */
    public static org.operaton.bpm.model.cmmn.CmmnModelInstance toOperaton(CmmnModelInstance model) {
        if (model == null) {
            return null;
        }
        return org.operaton.bpm.model.cmmn.Cmmn.readModelFromStream(stream(Cmmn.convertToString(model)));
    }

    /** Converts an Operaton DMN model; {@code null} for {@code null}. */
    public static DmnModelInstance toForeign(org.operaton.bpm.model.dmn.DmnModelInstance model) {
        if (model == null) {
            return null;
        }
        return Dmn.readModelFromStream(stream(towardsFluxnova(org.operaton.bpm.model.dmn.Dmn.convertToString(model))));
    }

    /** Converts a Fluxnova 7 DMN model; {@code null} for {@code null}. */
    public static org.operaton.bpm.model.dmn.DmnModelInstance toOperaton(DmnModelInstance model) {
        if (model == null) {
            return null;
        }
        return org.operaton.bpm.model.dmn.Dmn.readModelFromStream(stream(Dmn.convertToString(model)));
    }

    /** Rewrites Operaton's extension namespaces to Fluxnova's in element and attribute names and xmlns declarations. */
    static String towardsFluxnova(String xml) {
        Document document = parse(xml);
        rename(document, document.getDocumentElement());
        return write(document);
    }

    private static void rename(Document document, Element element) {
        NamedNodeMap attributes = element.getAttributes();
        Attr[] snapshot = new Attr[attributes.getLength()];
        for (int i = 0; i < snapshot.length; i++) {
            snapshot[i] = (Attr) attributes.item(i);
        }
        for (Attr attribute : snapshot) {
            if (XMLConstants.XMLNS_ATTRIBUTE_NS_URI.equals(attribute.getNamespaceURI())) {
                String fluxnova = fluxnovaFor(attribute.getValue());
                if (fluxnova != null) {
                    attribute.setValue(fluxnova);
                }
            } else {
                String fluxnova = fluxnovaFor(attribute.getNamespaceURI());
                if (fluxnova != null) {
                    document.renameNode(attribute, fluxnova, attribute.getName());
                }
            }
        }
        Element current = element;
        String fluxnova = fluxnovaFor(element.getNamespaceURI());
        if (fluxnova != null) {
            current = (Element) document.renameNode(element, fluxnova, element.getTagName());
        }
        for (Node child = current.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element childElement) {
                rename(document, childElement);
            }
        }
    }

    private static Document parse(String xml) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            return factory.newDocumentBuilder().parse(stream(xml));
        } catch (ParserConfigurationException | SAXException | IOException e) {
            throw new IllegalStateException("cannot parse the model XML written by Operaton: " + e.getMessage(), e);
        }
    }

    private static String write(Document document) {
        try {
            TransformerFactory factory = TransformerFactory.newInstance();
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
            var transformer = factory.newTransformer();
            transformer.setOutputProperty(OutputKeys.ENCODING, StandardCharsets.UTF_8.name());
            StringWriter out = new StringWriter();
            transformer.transform(new DOMSource(document), new StreamResult(out));
            return out.toString();
        } catch (TransformerException e) {
            throw new IllegalStateException("cannot write the rewritten model XML: " + e.getMessage(), e);
        }
    }

    private static ByteArrayInputStream stream(String xml) {
        return new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8));
    }
}
