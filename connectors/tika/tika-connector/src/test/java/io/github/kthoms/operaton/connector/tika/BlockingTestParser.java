/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika;

import java.io.InputStream;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.mime.MediaType;
import org.apache.tika.parser.AbstractParser;
import org.apache.tika.parser.ParseContext;
import org.xml.sax.ContentHandler;

/**
 * A test parser, found through the service loader, for {@code image/gif} (the tests read no GIF otherwise; a document that starts with {@code GIF89a}): it holds its
 * thread until {@link #RELEASE} is counted down and ignores interrupts, so a test can occupy a parse slot.
 */
public final class BlockingTestParser extends AbstractParser {
    private static final long serialVersionUID = 1L;

    public static final MediaType TYPE = MediaType.image("gif");
    public static volatile CountDownLatch RELEASE = new CountDownLatch(1);

    @Override
    public Set<MediaType> getSupportedTypes(ParseContext context) {
        return Set.of(TYPE);
    }

    @Override
    public void parse(InputStream stream, ContentHandler handler, Metadata metadata, ParseContext context) {
        CountDownLatch latch = RELEASE;
        boolean interrupted = false;
        while (latch.getCount() > 0) {
            try {
                latch.await();
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
