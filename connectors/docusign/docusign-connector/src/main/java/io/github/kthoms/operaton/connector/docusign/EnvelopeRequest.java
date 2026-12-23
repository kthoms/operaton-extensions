/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

import io.github.kthoms.operaton.connector.docusign.internal.Json;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * An envelope to create from a template. {@code transactionId} is what makes a retried job safe: DocuSign keeps it
 * for seven days and the connector looks the envelope up by it before it creates one.
 *
 * @param templateId the GUID of the template
 * @param signers the signer roles of the template with their tab values; at least one
 * @param emailSubject the e-mail subject, or {@code null} for the template's own
 * @param emailBlurb the e-mail body text, or {@code null} for the template's own
 * @param sent {@code true} sends the envelope at once, {@code false} leaves it as a draft ({@code created})
 * @param transactionId the idempotency key, a GUID
 */
public record EnvelopeRequest(
        String templateId,
        List<Signer> signers,
        String emailSubject,
        String emailBlurb,
        boolean sent,
        String transactionId) {

    private static final Pattern GUID =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    /** A signer role of a template. {@code tabs} maps a tab label to the value filled into it. */
    public record Signer(String roleName, String name, String email, Map<String, String> tabs) {

        public Signer {
            tabs = tabs == null ? Map.of() : new LinkedHashMap<>(tabs);
        }
    }

    public EnvelopeRequest {
        if (templateId == null || !GUID.matcher(templateId.trim()).matches()) {
            throw new DocusignException("docusign: templateId must be the GUID of a template");
        }
        if (signers == null || signers.isEmpty()) {
            throw new DocusignException("docusign: signers must list at least one signer role");
        }
        if (transactionId == null || !GUID.matcher(transactionId).matches()) {
            throw new DocusignException("docusign: transactionId must be a GUID");
        }
        for (Signer signer : signers) {
            requireText(signer.roleName(), "a signer's roleName");
            requireText(signer.name(), "a signer's name");
            requireText(signer.email(), "a signer's email");
            if (!signer.email().matches("[^\\s@]+@[^\\s@]+")) {
                throw new DocusignException("docusign: a signer's email is not an e-mail address");
            }
            signer.tabs().forEach((label, value) -> {
                requireText(label, "a tab label");
                if (value == null) {
                    throw new DocusignException("docusign: the value of tab '" + DocusignConnectHandler.sanitise(label)
                            + "' must not be null");
                }
            });
        }
        templateId = templateId.trim();
        signers = List.copyOf(signers);
    }

    /**
     * Reads the parameters of the create delegate: {@code templateId} (String), {@code signers} (a list of maps with
     * {@code roleName}, {@code name}, {@code email} and optionally {@code tabs}, a map of tab label to value),
     * {@code emailSubject}, {@code emailBlurb} and {@code sent} (boolean, default true).
     *
     * @param transactionSeed text that identifies the job, for example process instance id and activity instance id;
     *     the same seed gives the same transaction id
     */
    public static EnvelopeRequest fromParameters(
            String templateId,
            Object signers,
            String emailSubject,
            String emailBlurb,
            Boolean sent,
            String transactionSeed) {
        if (!(signers instanceof List<?> list)) {
            throw new DocusignException("docusign: signers must be a list of maps (roleName, name, email, tabs)");
        }
        List<Signer> parsed = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                throw new DocusignException("docusign: every signer must be a map (roleName, name, email, tabs)");
            }
            for (Object key : map.keySet()) {
                if (!List.of("roleName", "name", "email", "tabs").contains(String.valueOf(key))) {
                    throw new DocusignException(
                            "docusign: unknown signer field '" + DocusignConnectHandler.sanitise(String.valueOf(key))
                                    + "'" + " (roleName, name, email, tabs)");
                }
            }
            Map<String, String> tabs = new LinkedHashMap<>();
            Object rawTabs = map.get("tabs");
            if (rawTabs != null) {
                if (!(rawTabs instanceof Map<?, ?> tabMap)) {
                    throw new DocusignException("docusign: a signer's tabs must be a map of label to value");
                }
                tabMap.forEach((label, value) ->
                        tabs.put(String.valueOf(label), value == null ? null : String.valueOf(value)));
            }
            parsed.add(new Signer(text(map.get("roleName")), text(map.get("name")), text(map.get("email")), tabs));
        }
        String transactionId = UUID.nameUUIDFromBytes(transactionSeed.getBytes(StandardCharsets.UTF_8))
                .toString();
        return new EnvelopeRequest(templateId, parsed, emailSubject, emailBlurb, sent == null || sent, transactionId);
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }

    private static void requireText(String value, String what) {
        if (value == null || value.isBlank()) {
            throw new DocusignException("docusign: " + what + " is required");
        }
    }

    /** The JSON body of {@code POST /envelopes}. */
    String toJson() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("templateId", templateId);
        body.put("status", sent ? "sent" : "created");
        body.put("transactionId", transactionId);
        if (emailSubject != null) {
            body.put("emailSubject", emailSubject);
        }
        if (emailBlurb != null) {
            body.put("emailBlurb", emailBlurb);
        }
        List<Object> roles = new ArrayList<>();
        for (Signer signer : signers) {
            Map<String, Object> role = new LinkedHashMap<>();
            role.put("roleName", signer.roleName());
            role.put("name", signer.name());
            role.put("email", signer.email());
            if (!signer.tabs().isEmpty()) {
                List<Object> textTabs = new ArrayList<>();
                signer.tabs().forEach((label, value) -> {
                    Map<String, Object> tab = new LinkedHashMap<>();
                    tab.put("tabLabel", label);
                    tab.put("value", value);
                    textTabs.add(tab);
                });
                role.put("tabs", Map.of("textTabs", textTabs));
            }
            roles.add(role);
        }
        body.put("templateRoles", roles);
        return Json.write(body);
    }
}
