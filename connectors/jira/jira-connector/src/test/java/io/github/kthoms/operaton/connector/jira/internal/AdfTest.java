/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.jira.JiraDeployment;
import io.github.kthoms.operaton.connector.jira.JiraException;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AdfTest {

    @Test
    void aSingleLineBecomesOneParagraph() {
        assertThat(Json.write(Adf.fromText("Deploy failed")))
                .isEqualTo("{\"type\":\"doc\",\"version\":1,\"content\":[{\"type\":\"paragraph\","
                        + "\"content\":[{\"type\":\"text\",\"text\":\"Deploy failed\"}]}]}");
    }

    @Test
    void lineBreaksBecomeHardBreaksAndBlankLinesSeparateParagraphs() {
        assertThat(Json.write(Adf.fromText("one\r\ntwo\n  \nthree\n\n\nfour")))
                .isEqualTo("{\"type\":\"doc\",\"version\":1,\"content\":["
                        + "{\"type\":\"paragraph\",\"content\":[{\"type\":\"text\",\"text\":\"one\"},"
                        + "{\"type\":\"hardBreak\"},{\"type\":\"text\",\"text\":\"two\"}]},"
                        + "{\"type\":\"paragraph\",\"content\":[{\"type\":\"text\",\"text\":\"three\"}]},"
                        + "{\"type\":\"paragraph\",\"content\":[{\"type\":\"text\",\"text\":\"four\"}]}]}");
    }

    @Test
    void markupCharactersAreKeptAsTextNotInterpreted() {
        Map<String, Object> doc = Adf.fromText("*not bold* {code} <b>x</b> \"quoted\" \\ back");

        assertThat(Adf.toText(doc)).isEqualTo("*not bold* {code} <b>x</b> \"quoted\" \\ back");
    }

    @Test
    void textWithoutContentFailsLoudly() {
        assertThatThrownBy(() -> Adf.fromText(" \n\n \r\n")).isInstanceOf(JiraException.class);
        assertThatThrownBy(() -> Adf.fromText("")).isInstanceOf(JiraException.class);
    }

    @Test
    void cloudGetsAdfAndDataCenterGetsTheText() {
        assertThat(Adf.body(JiraDeployment.CLOUD, "hi")).isInstanceOf(Map.class);
        assertThat(Adf.body(JiraDeployment.DATA_CENTER, "h1. hi")).isEqualTo("h1. hi");
    }

    @Test
    void textRoundTripsThroughAdf() {
        String text = "first line\nsecond line\n\nnew paragraph";

        assertThat(Adf.toText(Adf.fromText(text))).isEqualTo("first line\nsecond line\nnew paragraph");
    }

    @Test
    void jiraAdfWithListsMentionsAndCodeBlocksBecomesReadableText() {
        Object adf = Json.read("""
                {"type":"doc","version":1,"content":[
                 {"type":"heading","attrs":{"level":2},"content":[{"type":"text","text":"Steps"}]},
                 {"type":"orderedList","content":[
                   {"type":"listItem","content":[{"type":"paragraph","content":[{"type":"text","text":"open"}]}]},
                   {"type":"listItem","content":[{"type":"paragraph","content":[{"type":"text","text":"click"}]}]}]},
                 {"type":"bulletList","content":[
                   {"type":"listItem","content":[{"type":"paragraph","content":[{"type":"text","text":"a"}]}]}]},
                 {"type":"paragraph","content":[{"type":"mention","attrs":{"id":"1","text":"@alice"}},
                   {"type":"text","text":" please look"}]},
                 {"type":"codeBlock","content":[{"type":"text","text":"x = 1"}]}]}
                """);

        assertThat(Adf.toText(adf)).isEqualTo("Steps\n1. open\n2. click\n- a\n@alice please look\nx = 1");
    }

    @Test
    void plainStringsAndNullPassThroughWhenReading() {
        assertThat(Adf.toText("wiki text")).isEqualTo("wiki text");
        assertThat(Adf.toText(null)).isNull();
        assertThatThrownBy(() -> Adf.toText(42)).isInstanceOf(JiraException.class);
    }
}
