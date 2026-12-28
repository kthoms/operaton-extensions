/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.webdav.WebdavConnectorException;
import io.github.kthoms.operaton.connector.webdav.internal.MultiStatusParser.DavResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class MultiStatusParserTest {

    private static byte[] xml(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static final String OPEN = "<?xml version=\"1.0\" encoding=\"utf-8\"?><d:multistatus xmlns:d=\"DAV:\">";

    @Test
    void readsFilesCollectionsAndSkipsPropertiesTheServerCouldNotFind() {
        String doc = OPEN
                + "<d:response><d:href>/dav/dir/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/>"
                + "</d:resourcetype></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"
                + "<d:response><d:href>/dav/dir/a%20b.txt</d:href><d:propstat><d:prop><d:resourcetype/>"
                + "<d:getcontentlength>12</d:getcontentlength><d:getetag>\"e1\"</d:getetag>"
                + "<d:getcontenttype>text/plain</d:getcontenttype></d:prop><d:status>HTTP/1.1 200 OK</d:status>"
                + "</d:propstat><d:propstat><d:prop><d:getlastmodified/></d:prop>"
                + "<d:status>HTTP/1.1 404 Not Found</d:status></d:propstat></d:response></d:multistatus>";

        List<DavResponse> responses = MultiStatusParser.parse(xml(doc), 32);

        assertThat(responses).hasSize(2);
        assertThat(responses.get(0).collection()).isTrue();
        assertThat(responses.get(1).collection()).isFalse();
        assertThat(responses.get(1).href()).isEqualTo("/dav/dir/a%20b.txt");
        assertThat(responses.get(1).props())
                .containsEntry("getcontentlength", "12")
                .containsEntry("getetag", "\"e1\"")
                .containsEntry("getcontenttype", "text/plain")
                .doesNotContainKey("getlastmodified");
    }

    @Test
    void aResponseLevelStatusIsReported() {
        String doc = OPEN + "<d:response><d:href>/x</d:href><d:status>HTTP/1.1 423 Locked</d:status></d:response>"
                + "</d:multistatus>";

        assertThat(MultiStatusParser.parse(xml(doc), 32).get(0).status()).isEqualTo(423);
    }

    @Test
    void theNestingLimitIsInclusive() {
        // multistatus(1) > response(2) > href(3)
        String atLimit = OPEN + "<d:response><d:href>/x</d:href></d:response></d:multistatus>";

        assertThat(MultiStatusParser.parse(xml(atLimit), 3)).hasSize(1);
        assertThatThrownBy(() -> MultiStatusParser.parse(xml(atLimit), 2))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("nested deeper than max-xml-depth (2)");
    }

    @Test
    void aDeepDocumentFailsWithTheExceptionAndNeverWithAStackOverflow() {
        String deep = OPEN + "<x:a xmlns:x=\"urn:x\">".repeat(100_000);

        assertThatThrownBy(() -> MultiStatusParser.parse(xml(deep), 64))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("nested deeper than max-xml-depth (64)");
    }

    @Test
    void aDoctypeIsRefusedEvenWithoutAnEntity() {
        String doc = "<?xml version=\"1.0\"?><!DOCTYPE d:multistatus><d:multistatus xmlns:d=\"DAV:\"/>";

        assertThatThrownBy(() -> MultiStatusParser.parse(xml(doc), 32))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("DOCTYPE");
    }

    @Test
    void anEntityBombIsRefusedBeforeItExpands() {
        String bomb = "<?xml version=\"1.0\"?><!DOCTYPE d:multistatus [<!ENTITY a \"aaaaaaaaaa\">"
                + "<!ENTITY b \"&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;\">]><d:multistatus xmlns:d=\"DAV:\">&b;</d:multistatus>";

        assertThatThrownBy(() -> MultiStatusParser.parse(xml(bomb), 32))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("DOCTYPE");
    }

    @Test
    void aUtf16DocumentThatCouldHideADoctypeFromTheByteCheckIsRefused() {
        String doc = "<?xml version=\"1.0\" encoding=\"UTF-16\"?><!DOCTYPE d:multistatus [<!ENTITY x \"y\">]>"
                + "<d:multistatus xmlns:d=\"DAV:\"/>";

        assertThatThrownBy(() -> MultiStatusParser.parse(doc.getBytes(StandardCharsets.UTF_16), 32))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("not encoded in UTF-8");
    }

    @Test
    void aWrongRootAnEmptyDocumentAndMalformedXmlFail() {
        assertThatThrownBy(() -> MultiStatusParser.parse(xml("<html/>"), 32))
                .hasMessageContaining("not a WebDAV multistatus");
        assertThatThrownBy(() -> MultiStatusParser.parse(xml(""), 32))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("not well-formed XML");
        assertThatThrownBy(() -> MultiStatusParser.parse(xml(OPEN + "<d:response>"), 32))
                .hasMessageContaining("not well-formed XML");
        assertThatThrownBy(() -> MultiStatusParser.parse(xml(OPEN + "<d:response/></d:multistatus>"), 32))
                .hasMessageContaining("has no href");
    }

    @Test
    void aStatusLineThatCannotBeReadFails() {
        for (String line : new String[] {"200 OK", "HTTP/1.1", "HTTP/1.1 abc", "HTTP/1.1 99", "HTTP/1.1 600"}) {
            String doc = OPEN + "<d:response><d:href>/x</d:href><d:status>" + line + "</d:status></d:response>"
                    + "</d:multistatus>";
            assertThatThrownBy(() -> MultiStatusParser.parse(xml(doc), 32))
                    .isInstanceOf(WebdavConnectorException.class)
                    .hasMessageContaining("status line that cannot be read");
        }
    }
}
