/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.transform;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.xml.XMLConstants;
import javax.xml.transform.ErrorListener;
import javax.xml.transform.SourceLocator;
import javax.xml.transform.Templates;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerConfigurationException;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.URIResolver;
import javax.xml.transform.sax.SAXSource;
import javax.xml.transform.stream.StreamResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xml.sax.InputSource;
import org.xml.sax.SAXParseException;

/**
 * XSLT 1.0 with the JDK's processor, locked down: secure processing (which switches extension functions off), no
 * access to external stylesheets, DTDs or documents ({@code xsl:import}, {@code xsl:include} and {@code document()}
 * fail), stylesheet and input parsed with the secure parser of {@link XmlSupport} (a DOCTYPE, so every external entity,
 * fails), and the output written through a bounded writer. Stateless: a processor is created per call.
 */
final class XsltEngine {

    private static final Logger LOG = LoggerFactory.getLogger(XsltEngine.class);

    private static final URIResolver REFUSE_EXTERNAL = (href, base) -> {
        throw new TransformerException("Access to external resources is not allowed");
    };

    private final Settings settings;

    XsltEngine(Settings settings) {
        this.settings = settings;
    }

    Result transform(String stylesheet, Object input, Map<String, Object> parameters, Deadline deadline) {
        Collector collector = new Collector();
        Templates templates = compile(stylesheet, collector);
        deadline.check();
        BoundedWriter out = BoundedWriter.forResult(settings, deadline);
        try {
            Transformer transformer = templates.newTransformer();
            transformer.setErrorListener(collector);
            transformer.setURIResolver(REFUSE_EXTERNAL);
            parameters.forEach((name, value) -> transformer.setParameter(name, parameter(name, value)));
            transformer.transform(XmlSupport.saxSource(input, collector::record), new StreamResult(out));
        } catch (TransformerException e) {
            throw failure(e, collector, "The transformation failed");
        } catch (StackOverflowError e) {
            throw new DataTransformException(
                    "The transformation nests too deeply (stack overflow): check the stylesheet for runaway recursion");
        }
        deadline.check();
        return new Result(out.text(), true, out.bytes());
    }

    private Templates compile(String stylesheet, Collector collector) {
        try {
            TransformerFactory factory = factory(collector);
            return factory.newTemplates(
                    new SAXSource(XmlSupport.reader(collector::record), new InputSource(new StringReader(stylesheet))));
        } catch (TransformerConfigurationException e) {
            throw failure(e, collector, "The stylesheet cannot be compiled");
        }
    }

    private static TransformerFactory factory(Collector collector) {
        TransformerFactory factory = TransformerFactory.newDefaultInstance();
        try {
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
        } catch (TransformerConfigurationException | IllegalArgumentException e) {
            throw new IllegalStateException("The JDK XSLT processor cannot be configured securely", e);
        }
        factory.setURIResolver(REFUSE_EXTERNAL);
        factory.setErrorListener(collector);
        return factory;
    }

    private static Object parameter(String name, Object value) {
        if (value instanceof CharSequence text) {
            return text.toString();
        }
        if (value instanceof Boolean || value instanceof Number) {
            return value;
        }
        throw new DataTransformException(
                "The binding '%s' for the stylesheet must be a string, a number or a boolean, got %s"
                        .formatted(
                                name, value == null ? "null" : value.getClass().getName()));
    }

    private static DataTransformException failure(Throwable error, Collector collector, String what) {
        DataTransformException limit = LimitIOException.find(error);
        if (limit != null) {
            return limit;
        }
        SAXParseException parse = LimitIOException.findCause(error, SAXParseException.class);
        String detail = parse != null ? Collector.describe(parse) : collector.first();
        if (detail == null) {
            detail = XmlSupport.shorten(error.getMessage());
        }
        return DataTransformException.libraryFailure("%s: %s".formatted(what, detail), error);
    }

    /** Remembers the first error with its position; rethrows errors so the processor stops. */
    private static final class Collector implements ErrorListener {

        private final List<String> errors = new ArrayList<>();

        @Override
        public void warning(TransformerException e) {
            LOG.debug("XSLT warning: {}", e.getMessageAndLocation());
        }

        @Override
        public void error(TransformerException e) throws TransformerException {
            record(e);
            throw e;
        }

        @Override
        public void fatalError(TransformerException e) throws TransformerException {
            record(e);
            throw e;
        }

        void record(SAXParseException e) {
            errors.add(describe(e));
        }

        static String describe(SAXParseException e) {
            String where = e.getLineNumber() > 0
                    ? " (line %d, column %d)".formatted(e.getLineNumber(), e.getColumnNumber())
                    : "";
            return XmlSupport.shorten(e.getMessage()) + where;
        }

        private void record(TransformerException e) {
            SourceLocator locator = e.getLocator();
            String where = locator != null && locator.getLineNumber() > 0
                    ? " (line %d, column %d)".formatted(locator.getLineNumber(), locator.getColumnNumber())
                    : "";
            errors.add(XmlSupport.shorten(e.getMessage()) + where);
        }

        String first() {
            return errors.isEmpty() ? null : errors.get(0);
        }
    }
}
