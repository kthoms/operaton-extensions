/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.internal;

import io.github.kthoms.operaton.connector.confluence.ConfluenceClient;
import io.github.kthoms.operaton.connector.confluence.ConfluenceException;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads the answers of Confluence for pages (Cloud REST API v2, Data Center REST API: the members
 * {@code id}, {@code title}, {@code status}, {@code version.number}, {@code body.storage.value} and {@code
 * _links.webui} are the same on both) into response parameters. Not API.
 */
final class PageView {

    private static final Logger LOG = LoggerFactory.getLogger(PageView.class);

    private PageView() {}

    /** The page as the result of {@code confluence-get-page}; the space is {@code spaceId} on Cloud, {@code spaceKey} on Data Center. */
    static Map<String, Object> detail(ConfluenceClient client, Map<String, Object> page) {
        Map<String, Object> view = new HashMap<>();
        view.put("pageId", text(page, "id", "the page"));
        view.put("title", text(page, "title", "the page"));
        view.put("status", text(page, "status", "the page"));
        view.put("version", version(page));
        view.put("pageUrl", url(client, page));
        String body = storageBody(page);
        if (body == null) {
            throw new ConfluenceException("Confluence answered the page without 'body.storage.value'");
        }
        view.put("body", body);
        if (client.isCloud()) {
            view.put("spaceId", text(page, "spaceId", "the page"));
            view.put("parentId", page.get("parentId") instanceof String p ? p : null);
        } else {
            if (!(member(page, "space") instanceof Map<?, ?> s && s.get("key") instanceof String k)) {
                throw new ConfluenceException("Confluence answered the page without 'space.key'");
            }
            view.put("spaceKey", k);
            view.put("parentId", parentId(page));
        }
        return view;
    }

    /** The version number the page is at. */
    static long version(Map<String, Object> page) {
        if (page.get("version") instanceof Map<?, ?> version && version.get("number") instanceof Number number) {
            return number.longValue();
        }
        throw new ConfluenceException("Confluence answered the page without 'version.number'");
    }

    /** The storage format body; {@code null} when the answer carries no body (a page that was not expanded). */
    static String storageBody(Map<String, Object> page) {
        if (page.get("body") instanceof Map<?, ?> body
                && body.get("storage") instanceof Map<?, ?> storage
                && storage.get("value") instanceof String value) {
            return value;
        }
        return null;
    }

    /** The web UI URL of the page: the configured base URL plus the {@code _links.webui} of the answer. */
    static String url(ConfluenceClient client, Map<String, Object> page) {
        if (page.get("_links") instanceof Map<?, ?> links && links.get("webui") instanceof String webui) {
            return client.webUrl(webui);
        }
        throw new ConfluenceException("Confluence answered the page without '_links.webui'");
    }

    /** A text or whole number member, or {@code null} when the answer has none (only for answers of confirmed changes). */
    static String optText(Map<String, Object> object, String name) {
        Object value = object.get(name);
        if (value instanceof Number number && !(value instanceof Double) && !(value instanceof Float)) {
            return String.valueOf(number.longValue());
        }
        return value instanceof String text && !text.isBlank() ? text : null;
    }

    static Long optVersion(Map<String, Object> page) {
        return page.get("version") instanceof Map<?, ?> version && version.get("number") instanceof Number number
                ? Long.valueOf(number.longValue())
                : null;
    }

    /**
     * The web UI URL for the answer of a confirmed change: {@code null} when the answer has no {@code _links.webui},
     * and {@code null} with a WARN when it is not a path below the web root (the change is applied, so the job must
     * not fail; a link that could point to another host is never built).
     */
    static String optUrl(ConfluenceClient client, Map<String, Object> page) {
        if (page.get("_links") instanceof Map<?, ?> links && links.get("webui") instanceof String webui) {
            if (ConfluenceClient.isWebPath(webui)) {
                return client.webUrl(webui);
            }
            LOG.warn("Confluence confirmed the change but its answer holds a web UI link that is not a path below the"
                    + " web root; pageUrl stays unset");
        }
        return null;
    }

    /** A search result's URL: {@code null} when it has no {@code _links.webui}; a malformed link fails the read. */
    private static String briefUrl(ConfluenceClient client, Map<String, Object> content) {
        return content.get("_links") instanceof Map<?, ?> links && links.get("webui") instanceof String webui
                ? client.webUrl(webui)
                : null;
    }

    static String text(Map<String, Object> object, String name, String what) {
        Object value = object.get(name);
        if (value instanceof Number number && !(value instanceof Double) && !(value instanceof Float)) {
            return String.valueOf(number.longValue());
        }
        if (!(value instanceof String text) || text.isBlank()) {
            throw new ConfluenceException("Confluence answered " + what + " without '" + name + "'");
        }
        return text;
    }

    /** The id of the closest ancestor of a Data Center page ({@code ancestors} is ordered from the root). */
    private static String parentId(Map<String, Object> page) {
        if (page.get("ancestors") instanceof java.util.List<?> ancestors
                && !ancestors.isEmpty()
                && ancestors.get(ancestors.size() - 1) instanceof Map<?, ?> parent
                && parent.get("id") instanceof String id) {
            return id;
        }
        return null;
    }

    private static Object member(Map<String, Object> object, String name) {
        return object.get(name);
    }

    /**
     * One entry of a content search result. Only the {@code id} is required: a content search can return
     * attachments, comments and pages whose members differ between Cloud and Data Center, so a missing {@code type},
     * {@code title} or {@code _links.webui} is {@code null} for that entry and never fails the whole search. A
     * {@code webui} that is not a path below the web root fails the read.
     */
    static Map<String, Object> brief(ConfluenceClient client, Map<String, Object> content) {
        Map<String, Object> view = new HashMap<>();
        view.put("id", text(content, "id", "a search result"));
        view.put("type", optText(content, "type"));
        view.put("title", optText(content, "title"));
        view.put("status", content.get("status") instanceof String s ? s : null);
        view.put(
                "spaceKey", content.get("space") instanceof Map<?, ?> s && s.get("key") instanceof String k ? k : null);
        view.put(
                "version",
                content.get("version") instanceof Map<?, ?> v && v.get("number") instanceof Number n
                        ? Long.valueOf(n.longValue())
                        : null);
        view.put("url", briefUrl(client, content));
        return view;
    }
}
