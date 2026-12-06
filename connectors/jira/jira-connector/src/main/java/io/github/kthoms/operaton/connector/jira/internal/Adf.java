/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira.internal;

import io.github.kthoms.operaton.connector.jira.JiraDeployment;
import io.github.kthoms.operaton.connector.jira.JiraException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Conversion between plain text and the Atlassian Document Format (ADF) that Jira Cloud's REST API
 * v3 uses for descriptions and comments. Plain text becomes paragraphs (a blank line separates
 * them) with hard line breaks; ADF read from an issue becomes plain text again. Not API.
 */
public final class Adf {

    private Adf() {}

    /**
     * The value of a description or comment field for {@code deployment}: an ADF document for
     * Cloud (API v3), the text itself for Data Center (API v2, which takes wiki markup as text).
     */
    public static Object body(JiraDeployment deployment, String text) {
        return deployment == JiraDeployment.CLOUD ? fromText(text) : text;
    }

    /**
     * Plain text as an ADF document.
     *
     * @throws JiraException when the text has no content
     */
    public static Map<String, Object> fromText(String text) {
        List<Object> paragraphs = new ArrayList<>();
        List<Object> inline = new ArrayList<>();
        for (String line : text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1)) {
            if (line.isBlank()) {
                flush(paragraphs, inline);
            } else {
                if (!inline.isEmpty()) {
                    inline.add(Map.of("type", "hardBreak"));
                }
                Map<String, Object> node = new LinkedHashMap<>();
                node.put("type", "text");
                node.put("text", line);
                inline.add(node);
            }
        }
        flush(paragraphs, inline);
        if (paragraphs.isEmpty()) {
            throw new JiraException("The text has no content");
        }
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("type", "doc");
        doc.put("version", 1);
        doc.put("content", paragraphs);
        return doc;
    }

    private static void flush(List<Object> paragraphs, List<Object> inline) {
        if (inline.isEmpty()) {
            return;
        }
        Map<String, Object> paragraph = new LinkedHashMap<>();
        paragraph.put("type", "paragraph");
        paragraph.put("content", new ArrayList<>(inline));
        paragraphs.add(paragraph);
        inline.clear();
    }

    /**
     * The plain text of a description or comment as Jira returns it: ADF (a map) becomes text with
     * one line per block, a string (API v2) is returned as it is, {@code null} stays {@code null}.
     */
    public static String toText(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof CharSequence text) {
            return text.toString();
        }
        if (value instanceof Map<?, ?> node) {
            StringBuilder out = new StringBuilder();
            append(out, node);
            return out.toString().stripTrailing();
        }
        throw new JiraException(
                "Cannot read a Jira text field of type " + value.getClass().getSimpleName());
    }

    private static void append(StringBuilder out, Map<?, ?> node) {
        String type = node.get("type") instanceof String t ? t : "";
        switch (type) {
            case "text" -> out.append(node.get("text") instanceof String s ? s : "");
            case "hardBreak" -> out.append('\n');
            case "mention" -> out.append(attr(node, "text"));
            case "emoji" -> out.append(attr(node, "text"));
            case "inlineCard" -> out.append(attr(node, "url"));
            case "bulletList", "orderedList" -> {
                int index = 1;
                if (node.get("content") instanceof List<?> items) {
                    for (Object item : items) {
                        out.append("orderedList".equals(type) ? (index++) + ". " : "- ");
                        children(out, item);
                        newline(out);
                    }
                }
            }
            case "paragraph", "heading", "codeBlock", "blockquote", "listItem", "panel", "tableCell", "tableHeader" -> {
                children(out, node);
                newline(out);
            }
            default -> children(out, node);
        }
    }

    private static void children(StringBuilder out, Object parent) {
        if (parent instanceof Map<?, ?> node && node.get("content") instanceof List<?> content) {
            for (Object child : content) {
                if (child instanceof Map<?, ?> childNode) {
                    append(out, childNode);
                }
            }
        }
    }

    private static void newline(StringBuilder out) {
        if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') {
            out.append('\n');
        }
    }

    private static String attr(Map<?, ?> node, String name) {
        return node.get("attrs") instanceof Map<?, ?> attrs && attrs.get(name) instanceof String s ? s : "";
    }
}
