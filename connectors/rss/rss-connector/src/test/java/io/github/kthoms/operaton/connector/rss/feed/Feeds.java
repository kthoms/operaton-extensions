/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.feed;

import java.util.ArrayList;
import java.util.List;

/**
 * Hand-written feeds in the shapes of RSS 2.0 (https://www.rssboard.org/rss-specification) and Atom 1.0 (RFC 4287),
 * newest entry first as feeds list them.
 */
public final class Feeds {

    private Feeds() {}

    /** An RSS 2.0 document with the given items. */
    public static String rss(String... items) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <rss version="2.0" xmlns:dc="http://purl.org/dc/elements/1.1/">
                  <channel>
                    <title>Regulator notices</title>
                    <link>https://regulator.example.org/notices</link>
                    <description>Notices of the regulator</description>
                %s
                  </channel>
                </rss>
                """.formatted(String.join("\n", items));
    }

    /** An RSS item with a guid, a link, a pubDate (RFC 822) and a title. */
    public static String item(String guid, String pubDate, String title) {
        return """
                    <item>
                      <guid isPermaLink="false">%s</guid>
                      <title>%s</title>
                      <link>https://regulator.example.org/notices/%s</link>
                      <pubDate>%s</pubDate>
                      <description>Summary of %s</description>
                    </item>""".formatted(guid, title, guid, pubDate, title);
    }

    /** An Atom 1.0 document with the given entries. */
    public static String atom(String... entries) {
        return """
                <?xml version="1.0" encoding="utf-8"?>
                <feed xmlns="http://www.w3.org/2005/Atom">
                  <title>Standards updates</title>
                  <link href="https://standards.example.org/"/>
                  <id>urn:uuid:60a76c80-d399-11d9-b93c-0003939e0af6</id>
                  <updated>2026-03-03T10:00:00Z</updated>
                  <author><name>Standards body</name></author>
                %s
                </feed>
                """.formatted(String.join("\n", entries));
    }

    /** An Atom entry with an id, a title, updated and (when not null) published. */
    public static String entry(String id, String updated, String published, String title) {
        return """
                  <entry>
                    <title>%s</title>
                    <link href="https://standards.example.org/%s"/>
                    <id>%s</id>
                    <updated>%s</updated>
                    %s
                    <summary>About %s</summary>
                  </entry>""".formatted(
                        title,
                        id.replace(':', '-'),
                        id,
                        updated,
                        published == null ? "" : "<published>" + published + "</published>",
                        title);
    }

    /** An RSS document with {@code count} dated items, newest first: guid {@code n-<count>} down to {@code n-1}. */
    public static String rssWith(int count) {
        List<String> items = new ArrayList<>();
        for (int i = count; i >= 1; i--) {
            items.add(
                    item("n-" + i, "Mon, 02 Mar 2026 %02d:%02d:00 GMT".formatted(i / 60 % 24, i % 60), "Notice " + i));
        }
        return rss(items.toArray(String[]::new));
    }
}
