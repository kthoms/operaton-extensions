/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.variableencryption;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.operaton.bpm.container.impl.metadata.BpmPlatformXmlParse;
import org.operaton.bpm.container.impl.metadata.BpmPlatformXmlParser;
import org.operaton.bpm.container.impl.metadata.spi.BpmPlatformXml;

/**
 * Parses a {@code bpm-platform.xml} with the engine's own parser, as the container does at startup: the properties of
 * the first plugin of the first process engine, with {@code ${...}} resolved against the system properties and the
 * text of each property kept as written (not trimmed).
 */
final class BpmPlatformXmlSupport {

    private BpmPlatformXmlSupport() {}

    static Map<String, String> pluginProperties(String xml) {
        BpmPlatformXmlParse parse = new BpmPlatformXmlParser().createParse();
        parse.sourceInputStream(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        parse.execute();
        BpmPlatformXml parsed = parse.getBpmPlatformXml();
        return parsed.getProcessEngines().get(0).getPlugins().get(0).getProperties();
    }
}
