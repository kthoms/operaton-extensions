/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import io.github.kthoms.operaton.plugin.sladeadlines.SlaDeadlinesException;
import io.github.kthoms.operaton.plugin.sladeadlines.SlaScope;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.operaton.bpm.engine.impl.bpmn.parser.BpmnParse;
import org.operaton.bpm.engine.impl.util.xml.Element;

/**
 * Reads the {@code sla.*} Operaton extension properties of a BPMN element:
 *
 * <pre>{@code
 * <extensionElements>
 *   <operaton:properties>
 *     <operaton:property name="sla.duration" value="PT4H"/>
 *     <operaton:property name="sla.name" value="first-response"/>
 *   </operaton:properties>
 * </extensionElements>
 * }</pre>
 *
 * Any other {@code sla.} property is rejected, so a typo never silently drops an SLA.
 */
public final class SlaProperties {

    /** Property: the SLA duration (required). */
    public static final String DURATION = "sla.duration";

    /** Property: the SLA name reported with a breach (optional). */
    public static final String NAME = "sla.name";

    /** Prefix of every property this plugin owns. */
    public static final String PREFIX = "sla.";

    private static final int MAX_EXPRESSION_LENGTH = 200;

    private static final Pattern NAME_PATTERN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,99}");

    private SlaProperties() {}

    /**
     * Reads the SLA of a process or user task element.
     *
     * @param element the BPMN element
     * @param scope what the element is
     * @param elementId id of the element
     * @param processKey key of the process definition, for messages
     * @return the SLA, empty if the element declares no {@code sla.*} property
     * @throws SlaDeadlinesException on an unknown property, a missing or invalid duration or an invalid name
     */
    public static Optional<SlaSpec> read(Element element, SlaScope scope, String elementId, String processKey) {
        Map<String, String> properties = slaProperties(element, where(element, elementId, processKey));
        if (properties.isEmpty()) {
            return Optional.empty();
        }
        String where = where(element, elementId, processKey);
        for (String key : properties.keySet()) {
            if (!key.equals(DURATION) && !key.equals(NAME)) {
                throw new SlaDeadlinesException(
                        where + ": unknown property '" + key + "', supported are " + DURATION + " and " + NAME);
            }
        }
        String duration = properties.get(DURATION);
        if (duration == null) {
            throw new SlaDeadlinesException(where + ": '" + NAME + "' is set but '" + DURATION + "' is missing");
        }
        String durationText;
        if (DurationText.isExpression(duration)) {
            durationText = duration.strip();
            if (durationText.length() > MAX_EXPRESSION_LENGTH) {
                throw new SlaDeadlinesException(where + ": the expression of '" + DURATION + "' is longer than "
                        + MAX_EXPRESSION_LENGTH + " characters");
            }
        } else {
            durationText = DurationText.require(duration, where + " property '" + DURATION + "'");
        }
        String name = properties.get(NAME);
        if (name == null) {
            name = scope == SlaScope.PROCESS ? "process" : elementId;
        } else if (!NAME_PATTERN.matcher(name).matches()) {
            throw new SlaDeadlinesException(where + ": '" + NAME + "' must match " + NAME_PATTERN.pattern()
                    + " (letters, digits, '.', '_' and '-', at most 100 characters) but is '" + name + "'");
        }
        return Optional.of(new SlaSpec(scope, name, durationText, elementId));
    }

    /**
     * Fails if a flow node other than a user task declares an {@code sla.*} property.
     *
     * @throws SlaDeadlinesException naming the element
     */
    public static void rejectOn(Element element, String elementId, String processKey) {
        String where = where(element, elementId, processKey);
        if (!slaProperties(element, where).isEmpty()) {
            throw new SlaDeadlinesException(
                    where + ": 'sla.*' properties are supported on the process and on user tasks"
                            + " only, remove them or move the SLA to a user task");
        }
    }

    private static String where(Element element, String elementId, String processKey) {
        return "process".equals(element.getTagName())
                ? "process '" + processKey + "'"
                : element.getTagName() + " '" + elementId + "' of process '" + processKey + "'";
    }

    private static Map<String, String> slaProperties(Element element, String where) {
        Element extensions = element.element("extensionElements");
        if (extensions == null) {
            return Map.of();
        }
        Element properties = extensions.elementNS(BpmnParse.OPERATON_BPMN_EXTENSIONS_NS, "properties");
        if (properties == null) {
            return Map.of();
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Element property : properties.elementsNS(BpmnParse.OPERATON_BPMN_EXTENSIONS_NS, "property")) {
            String name = property.attribute("name");
            if (name == null || !name.startsWith(PREFIX)) {
                continue;
            }
            String value = property.attribute("value");
            if (value == null || value.isBlank()) {
                throw new SlaDeadlinesException(where + ": property '" + name + "' has no value");
            }
            if (result.put(name, value) != null) {
                throw new SlaDeadlinesException(where + ": property '" + name + "' is declared twice");
            }
        }
        return result;
    }
}
