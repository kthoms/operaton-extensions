/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.confluence.ConfluenceException;
import org.junit.jupiter.api.Test;

class StorageTest {

    @Test
    void theDefaultFormatIsTextAndEscapesMarkup() {
        assertThat(Storage.toStorage("op", null, "<ac:structured-macro ac:name=\"html\"/> & ]]> 'x'"))
                .isEqualTo("<p>&lt;ac:structured-macro ac:name=&quot;html&quot;/&gt; &amp; ]]&gt; 'x'</p>");
    }

    @Test
    void storageIsSentAsItIsOnlyWhenAskedFor() {
        assertThat(Storage.toStorage("op", "storage", "<p>x</p>")).isEqualTo("<p>x</p>");
        assertThat(Storage.toStorage("op", "STORAGE", "<p>x</p>")).isEqualTo("<p>x</p>");
        assertThat(Storage.toStorage("op", "Text", "<p>x</p>")).isEqualTo("<p>&lt;p&gt;x&lt;/p&gt;</p>");
    }

    @Test
    void paragraphsFollowBlankLinesAndSingleBreaksBecomeBr() {
        assertThat(Storage.toStorage("op", "text", "a\r\nb\n\n\n  c  \r\rd"))
                .isEqualTo("<p>a<br/>b</p><p>c</p><p>d</p>");
        assertThat(Storage.toStorage("op", "text", "")).isEmpty();
        assertThat(Storage.toStorage("op", "text", " \n\n ")).isEmpty();
    }

    @Test
    void anXmlInvalidControlCharacterIsRefusedAndNotEchoedRaw() {
        assertThatThrownBy(() -> Storage.toStorage("op", "text", "a\u0000b"))
                .isInstanceOf(ConfluenceException.class)
                .hasMessageContaining("U+0000")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("\u0000"));
        assertThat(Storage.toStorage("op", "text", "a\tb")).isEqualTo("<p>a\tb</p>");
    }

    @Test
    void anUnknownFormatFails() {
        assertThatThrownBy(() -> Storage.toStorage("op", "wiki", "x"))
                .hasMessageContaining("'bodyFormat' must be 'storage' or 'text'");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {"a\uFFFEb", "a\uFFFFb", "a\uD800b", "a\uDC00b", "\uDC00\uD800", "end\uD83D"})
    void aCharacterXmlOneDotZeroDoesNotAllowIsRefused(String text) {
        assertThatThrownBy(() -> Storage.toStorage("op", "text", text))
                .isInstanceOf(ConfluenceException.class)
                .hasMessageContaining("cannot hold");
    }

    @Test
    void validNonAsciiTextIsKeptIncludingASurrogatePairAndU_FFFD() {
        assertThat(Storage.toStorage("op", "text", "\uD83D\uDE00 \uFFFD \u00e4\u20ac"))
                .isEqualTo("<p>\uD83D\uDE00 \uFFFD \u00e4\u20ac</p>");
    }
}
