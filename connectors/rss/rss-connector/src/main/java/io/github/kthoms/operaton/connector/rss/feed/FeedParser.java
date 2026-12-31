/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.feed;

import com.rometools.rome.feed.WireFeed;
import com.rometools.rome.feed.synd.SyndCategory;
import com.rometools.rome.feed.synd.SyndEntry;
import com.rometools.rome.feed.synd.SyndFeed;
import com.rometools.rome.feed.synd.SyndFeedImpl;
import com.rometools.rome.io.FeedException;
import com.rometools.rome.io.SAXBuilder;
import com.rometools.rome.io.WireFeedInput;
import com.rometools.rome.io.XmlReader;
import io.github.kthoms.operaton.connector.rss.RssConnectorException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.jdom2.input.JDOMParseException;
import org.xml.sax.Attributes;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.XMLFilterImpl;

/**
 * Reads RSS (0.90 to 2.0) and Atom (0.3, 1.0) with ROME. XXE-safe: a document with a {@code DOCTYPE} is refused, so
 * there are no DTDs, no entity declarations and no external entities (ROME's hardened SAX builder with
 * {@code allowDoctypes=false}, which also switches external entities and external DTD loading off); elements nested
 * deeper than {@value #MAX_DEPTH} levels are refused while parsing. The character set comes from the byte order mark,
 * the XML declaration and the {@code Content-Type} of the answer (ROME's {@link XmlReader}). Thread-safe: every call
 * builds its own parser.
 */
final class FeedParser {

    /** The deepest element nesting accepted. */
    static final int MAX_DEPTH = 64;

    private final int maxEntries;

    FeedParser(int maxEntries) {
        this.maxEntries = maxEntries;
    }

    /**
     * A parsed feed.
     *
     * @param type ROME's name of the format ({@code rss_2.0}, {@code atom_1.0}, ...)
     * @param title the title of the feed, or {@code null}
     * @param link the link of the feed, or {@code null}
     * @param entries the entries in feed order
     */
    record Feed(String type, String title, String link, List<FeedEntry> entries) {}

    /**
     * Parses a feed.
     *
     * @param body the bytes of the feed
     * @param contentType the {@code Content-Type} of the answer, or {@code null}
     * @param host the host it came from, for messages
     * @throws RssConnectorException when the document declares a {@code DOCTYPE}, nests too deep, is not well-formed,
     *     is no RSS or Atom feed or has more than {@code maxEntries} entries
     */
    Feed parse(byte[] body, String contentType, String host) {
        WireFeed wireFeed;
        HardenedInput input = new HardenedInput();
        try (XmlReader reader = new XmlReader(new ByteArrayInputStream(body), contentType, true)) {
            wireFeed = input.build(reader);
        } catch (IllegalArgumentException e) {
            // ROME's answer for a well-formed document of another kind (an HTML page, an error document)
            throw RssConnectorException.libraryFailure(
                    "The answer of %s is not an RSS or Atom feed".formatted(HostPolicy.clean(host)), e);
        } catch (FeedException e) {
            if (input.tooDeep()) {
                throw new RssConnectorException(
                        "The feed from %s nests elements deeper than %d levels, which is refused"
                                .formatted(HostPolicy.clean(host), MAX_DEPTH),
                        new RssConnectorException.LibraryFailure(e));
            }
            throw parseFailure(e, host);
        } catch (IOException e) {
            throw RssConnectorException.libraryFailure(
                    "The character set of the feed from %s cannot be read".formatted(HostPolicy.clean(host)), e);
        }
        SyndFeed feed = new SyndFeedImpl(wireFeed);
        List<SyndEntry> syndEntries = feed.getEntries();
        if (syndEntries.size() > maxEntries) {
            throw new RssConnectorException("The feed from %s has %d entries, more than the limit of %d (maxEntries)"
                    .formatted(HostPolicy.clean(host), syndEntries.size(), maxEntries));
        }
        List<FeedEntry> entries = new ArrayList<>(syndEntries.size());
        for (int i = 0; i < syndEntries.size(); i++) {
            entries.add(entry(i + 1, syndEntries.get(i)));
        }
        return new Feed(wireFeed.getFeedType(), text(feed.getTitle()), text(feed.getLink()), entries);
    }

    private static FeedEntry entry(int position, SyndEntry entry) {
        String link = text(entry.getLink());
        String id = text(entry.getUri());
        List<String> categories = entry.getCategories().stream()
                .map(SyndCategory::getName)
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(name -> !name.isEmpty())
                .toList();
        return new FeedEntry(
                position,
                id != null ? id : link,
                text(entry.getTitle()),
                link,
                instant(entry.getPublishedDate()),
                instant(entry.getUpdatedDate()),
                text(entry.getAuthor()),
                entry.getDescription() == null
                        ? null
                        : text(entry.getDescription().getValue()),
                categories);
    }

    private static RssConnectorException parseFailure(FeedException e, String host) {
        String cleanHost = HostPolicy.clean(host);
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage();
            if (message != null && message.toUpperCase(Locale.ROOT).contains("DOCTYPE")) {
                return new RssConnectorException(
                        "The feed from %s declares a DOCTYPE, which is refused: no DTDs and no entities are read (XXE protection)"
                                .formatted(cleanHost),
                        new RssConnectorException.LibraryFailure(cause));
            }
            if (cause instanceof JDOMParseException parse) {
                return RssConnectorException.libraryFailure(
                        "The feed from %s is not well-formed XML (line %d)".formatted(cleanHost, parse.getLineNumber()),
                        parse);
            }
        }
        return RssConnectorException.libraryFailure(
                "The feed from %s cannot be read as RSS or Atom".formatted(cleanHost), e);
    }

    private static Instant instant(Date date) {
        return date == null ? null : date.toInstant();
    }

    private static String text(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * ROME's input with DOCTYPEs refused (the default, set explicitly) and a nesting limit. One instance per parse: it
     * remembers whether the limit stopped the parse (the parser wraps the filter's exception, so its type does not
     * survive in the cause chain).
     */
    private static final class HardenedInput extends WireFeedInput {

        private final DepthFilter filter = new DepthFilter();

        HardenedInput() {
            super(false, Locale.US);
            setAllowDoctypes(false);
        }

        @Override
        protected SAXBuilder createSAXBuilder() {
            SAXBuilder builder = super.createSAXBuilder();
            builder.setXMLFilter(filter);
            return builder;
        }

        boolean tooDeep() {
            return filter.tooDeep;
        }
    }

    /** Refuses elements nested deeper than {@link #MAX_DEPTH}, before the tree is built further. */
    private static final class DepthFilter extends XMLFilterImpl {
        private int depth;
        private boolean tooDeep;

        @Override
        public void startElement(String uri, String localName, String qName, Attributes atts) throws SAXException {
            if (++depth > MAX_DEPTH) {
                tooDeep = true;
                throw new TooDeepException();
            }
            super.startElement(uri, localName, qName, atts);
        }

        @Override
        public void endElement(String uri, String localName, String qName) throws SAXException {
            depth--;
            super.endElement(uri, localName, qName);
        }
    }

    /** The document nests deeper than {@link #MAX_DEPTH}. */
    private static final class TooDeepException extends SAXException {
        private static final long serialVersionUID = 1L;

        TooDeepException() {
            super("elements nested deeper than " + MAX_DEPTH + " levels");
        }
    }
}
