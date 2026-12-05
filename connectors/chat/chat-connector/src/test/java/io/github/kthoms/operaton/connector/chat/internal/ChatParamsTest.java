/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import io.github.kthoms.operaton.connector.chat.ChatException;
import io.github.kthoms.operaton.connector.chat.ChatField;
import io.github.kthoms.operaton.connector.chat.ChatLink;
import io.github.kthoms.operaton.connector.chat.ChatMessage;
import io.github.kthoms.operaton.connector.chat.Severity;
import io.github.kthoms.operaton.connector.chat.TextFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ChatParamsTest {

    private static ChatMessage message(Map<String, Object> parameters) {
        return ChatParams.message(parameters, true, Set.of());
    }

    @Test
    void readsAllScalarParameters() {
        ChatMessage m = message(Map.of(
                "config", "ops",
                "channel", "C1",
                "text", "hello",
                "format", "plain",
                "title", "T",
                "severity", "warn",
                "color", "#00ff00",
                "threadId", "123.456",
                "broadcast", "true"));

        assertThat(m.config()).isEqualTo("ops");
        assertThat(m.channel()).isEqualTo("C1");
        assertThat(m.text()).isEqualTo("hello");
        assertThat(m.format()).isEqualTo(TextFormat.PLAIN);
        assertThat(m.title()).isEqualTo("T");
        assertThat(m.severity()).isEqualTo(Severity.WARNING);
        assertThat(m.effectiveColor()).isEqualTo("#00ff00");
        assertThat(m.threadId()).isEqualTo("123.456");
        assertThat(m.broadcast()).isTrue();
    }

    @Test
    void blankValuesAreAbsentAndFormatDefaultsToMarkdown() {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("text", "hi");
        parameters.put("channel", " ");
        parameters.put("title", null);
        ChatMessage m = message(parameters);

        assertThat(m.channel()).isNull();
        assertThat(m.title()).isNull();
        assertThat(m.format()).isEqualTo(TextFormat.MARKDOWN);
        assertThat(m.severity()).isNull();
        assertThat(m.effectiveColor()).isNull();
    }

    @Test
    void severityAliasesAndErrors() {
        assertThat(Severity.parse("CRITICAL")).isEqualTo(Severity.ERROR);
        assertThat(Severity.parse("good")).isEqualTo(Severity.SUCCESS);
        assertThat(Severity.parse(" information ")).isEqualTo(Severity.INFO);
        assertThatThrownBy(() -> message(Map.of("text", "x", "severity", "loud")))
                .hasMessageContaining("Unknown severity 'loud'");
        assertThatThrownBy(() -> message(Map.of("text", "x", "format", "html")))
                .hasMessageContaining("Unknown text format 'html'");
        assertThatThrownBy(() -> message(Map.of("text", "x", "color", "red"))).hasMessageContaining("not a hex colour");
        assertThatThrownBy(() -> message(Map.of("text", "x", "broadcast", "maybe")))
                .hasMessageContaining("must be a boolean");
    }

    @Test
    void linksFromAListOfMapsAMapAndJson() {
        List<ChatLink> expected =
                List.of(new ChatLink("Open", "https://a.example/1"), new ChatLink("Docs", "https://a.example/2"));

        assertThat(message(Map.of(
                                "text",
                                "x",
                                "links",
                                List.of(
                                        Map.of("text", "Open", "url", "https://a.example/1"),
                                        Map.of("label", "Docs", "url", "https://a.example/2"))))
                        .links())
                .isEqualTo(expected);

        Map<String, Object> byLabel = new LinkedHashMap<>();
        byLabel.put("Open", "https://a.example/1");
        byLabel.put("Docs", "https://a.example/2");
        assertThat(message(Map.of("text", "x", "links", byLabel)).links()).isEqualTo(expected);

        assertThat(message(
                                Map.of(
                                        "text", "x",
                                        "links",
                                                "[{\"label\":\"Open\",\"url\":\"https://a.example/1\"},{\"title\":\"Docs\",\"url\":\"https://a.example/2\"}]"))
                        .links())
                .isEqualTo(expected);

        assertThat(message(Map.of("text", "x", "links", Map.of("label", "Only", "url", "https://a.example/3")))
                        .links())
                .containsExactly(new ChatLink("Only", "https://a.example/3"));
    }

    @Test
    void invalidLinksFailLoudly() {
        assertThatThrownBy(() -> message(Map.of("text", "x", "links", List.of("https://a.example"))))
                .hasMessageContaining("each entry of 'links' must be an object");
        assertThatThrownBy(() -> message(Map.of("text", "x", "links", List.of(Map.of("label", "L")))))
                .hasMessageContaining("needs a url");
        assertThatThrownBy(() -> message(
                        Map.of("text", "x", "links", List.of(Map.of("label", "L", "url", "javascript:alert(1)")))))
                .hasMessageContaining("absolute http or https URL");
        assertThatThrownBy(() -> message(Map.of("text", "x", "links", "[oops")))
                .hasMessageContaining("must be a list, a map or a JSON text");
        assertThatThrownBy(() -> message(Map.of("text", "x", "links", 42)))
                .hasMessageContaining("parameter 'links' must be a list, was Long");
    }

    @Test
    void fieldsFromAListOfMapsAMapAndJson() {
        List<ChatField> expected =
                List.of(new ChatField("Assignee", "alice", true), new ChatField("Due", "2026-12-01", false));

        assertThat(message(Map.of(
                                "text",
                                "x",
                                "fields",
                                List.of(
                                        Map.of("title", "Assignee", "value", "alice", "short", true),
                                        Map.of("key", "Due", "value", "2026-12-01"))))
                        .fields())
                .isEqualTo(expected);

        Map<String, Object> byKey = new LinkedHashMap<>();
        byKey.put("Assignee", "alice");
        byKey.put("Due", "2026-12-01");
        assertThat(message(Map.of("text", "x", "fields", byKey)).fields())
                .extracting(ChatField::title, ChatField::value)
                .containsExactly(tuple("Assignee", "alice"), tuple("Due", "2026-12-01"));

        assertThat(message(Map.of("text", "x", "fields", "[{\"name\":\"Count\",\"value\":3}]"))
                        .fields())
                .containsExactly(new ChatField("Count", "3"));
    }

    @Test
    void invalidFieldsFailLoudly() {
        assertThatThrownBy(() -> message(Map.of("text", "x", "fields", List.of("a"))))
                .hasMessageContaining("each entry of 'fields' must be an object");
        assertThatThrownBy(() -> message(Map.of("text", "x", "fields", List.of(Map.of("title", "T")))))
                .hasMessageContaining("has no value");
        Map<String, Object> nullValue = new LinkedHashMap<>();
        nullValue.put("Due", null);
        assertThatThrownBy(() -> message(Map.of("text", "x", "fields", nullValue)))
                .hasMessageContaining("'Due' has no value");
    }

    @Test
    void mentionsFromAListCommaSeparatedTextAndJson() {
        assertThat(message(Map.of("text", "x", "mentions", List.of("U1", "@here")))
                        .mentions())
                .containsExactly("U1", "@here");
        assertThat(message(Map.of("text", "x", "mentions", "alice, bob ,,@all")).mentions())
                .containsExactly("alice", "bob", "@all");
        assertThat(message(Map.of("text", "x", "mentions", "[\"alice\",\"bob\"]"))
                        .mentions())
                .containsExactly("alice", "bob");
        assertThat(message(Map.of("text", "x", "mentions", " ")).mentions()).isEmpty();
    }

    @Test
    void aMessageWithoutContentIsRejected() {
        assertThatThrownBy(() -> message(Map.of("channel", "C1")))
                .hasMessageContaining("at least one of text, title or fields");
        assertThatThrownBy(() -> message(Map.of("text", "x", "broadcast", true)))
                .hasMessageContaining("broadcast only applies to a thread reply");
    }

    @Test
    void secretsAndEndpointsAreNeverAcceptedAsCallInput() {
        for (String name : List.of(
                "token",
                "webhookUrl",
                "webhook-url",
                "url",
                "baseUrl",
                "headers",
                "apiKey",
                "Authorization",
                "password")) {
            assertThatThrownBy(() -> message(Map.of("text", "x", name, "s3cr3t")))
                    .as(name)
                    .isInstanceOf(ChatException.class)
                    .hasMessageContaining("parameter '" + name + "' is not accepted")
                    .hasMessageContaining("never call input")
                    .hasMessageNotContaining("s3cr3t");
        }
    }

    @Test
    void unknownParametersFailInStrictModeOnly() {
        assertThatThrownBy(() -> message(Map.of("text", "x", "mesage", "typo")))
                .hasMessageContaining("unknown parameter 'mesage'")
                .hasMessageContaining("threadId");
        ChatMessage lenient =
                ChatParams.message(Map.of("text", "x", "token", "local variable", "other", 1), false, Set.of());
        assertThat(lenient.text()).isEqualTo("x");
        assertThat(ChatParams.message(Map.of("text", "x", "resultPrefix", "p"), true, Set.of("resultPrefix"))
                        .text())
                .isEqualTo("x");
    }

    @Test
    void structuredParametersCannotBePassedWhereTextIsExpected() {
        assertThatThrownBy(() -> message(Map.of("text", List.of("a"))))
                .hasMessageContaining("parameter 'text' must be text");
    }
}
