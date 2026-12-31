/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.service;

import io.github.kthoms.operaton.connector.barcode.BarcodeConnectorException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * GS1 element strings: a sequence of application identifiers (AI) with their data, as in {@code (01)09501101530003
 * (17)270101(10)AB-123}. The human-readable form puts each AI in parentheses; the encoded form concatenates them and
 * ends every element of variable length that another element follows with the separator {@code FNC1}, which a
 * decoded string carries as the group separator character {@value #GS} (U+001D).
 *
 * <p>The length of an AI (2, 3 or 4 digits) and whether its data has a predefined length are taken from its first two
 * digits, as the GS1 General Specifications assign them (section 3, "GS1 Application Identifiers", and the table of
 * element strings with predefined length, figure 7.8.5-2). An AI whose first two digits are not assigned there is
 * refused. The data is not checked beyond its length: check digits, dates and the character set of each AI are the
 * process's concern. Stateless.
 */
public final class Gs1 {

    /** The group separator, the decoded form of {@code FNC1} between two elements. */
    public static final char GS = '\u001D';

    private Gs1() {}

    /** One element: an application identifier and its data. */
    public record Element(String ai, String data) {}

    /**
     * The length of the AIs that start with the two digits of the index (2, 3 or 4), or 0 when no AI starts with them.
     */
    private static final int[] AI_LENGTH = new int[100];

    /** The length of AI plus data of an element with predefined length, by its first two digits, or 0 when variable. */
    private static final int[] PREDEFINED_LENGTH = new int[100];

    static {
        for (int prefix : new int[] {0, 1, 2, 10, 11, 12, 13, 15, 16, 17, 20, 21, 22, 30, 37}) {
            AI_LENGTH[prefix] = 2;
        }
        for (int prefix = 90; prefix <= 99; prefix++) {
            AI_LENGTH[prefix] = 2;
        }
        for (int prefix : new int[] {23, 24, 25, 40, 41, 42, 71}) {
            AI_LENGTH[prefix] = 3;
        }
        for (int prefix : new int[] {31, 32, 33, 34, 35, 36, 39, 43, 70, 72, 80, 81, 82}) {
            AI_LENGTH[prefix] = 4;
        }
        PREDEFINED_LENGTH[0] = 20;
        PREDEFINED_LENGTH[1] = 16;
        PREDEFINED_LENGTH[2] = 16;
        for (int prefix : new int[] {11, 12, 13, 15, 16, 17}) {
            PREDEFINED_LENGTH[prefix] = 8;
        }
        PREDEFINED_LENGTH[20] = 4;
        for (int prefix = 31; prefix <= 36; prefix++) {
            PREDEFINED_LENGTH[prefix] = 10;
        }
        PREDEFINED_LENGTH[41] = 16;
    }

    /**
     * Parses element strings in either form: the human-readable form when the text starts with {@code (}, otherwise
     * the encoded form with {@value #GS} as the separator.
     *
     * @throws BarcodeConnectorException for an empty text, an AI that is not assigned or has the wrong number of
     *     digits, missing data, data of the wrong length for an AI with predefined length, a missing separator, or an AI
     *     given twice
     */
    public static List<Element> parse(String text) {
        if (text == null || text.isEmpty()) {
            throw new BarcodeConnectorException("The GS1 element string is empty");
        }
        return unique(text.charAt(0) == '(' ? parseHumanReadable(text) : parseEncoded(text));
    }

    /**
     * Parses the text a barcode decoded to, which is always the encoded form with {@value #GS} as the separator, even
     * when it starts with {@code (}: such a text is data that was read from an image and is never taken for the
     * human-readable form. No message of a failure quotes the text.
     *
     * @throws BarcodeConnectorException as {@link #parse}
     */
    public static List<Element> parseDecoded(String text) {
        if (text == null || text.isEmpty()) {
            throw new BarcodeConnectorException("The GS1 element string is empty");
        }
        return unique(parseEncoded(text));
    }

    private static List<Element> unique(List<Element> elements) {
        Map<String, Element> seen = new LinkedHashMap<>();
        for (Element element : elements) {
            if (seen.put(element.ai(), element) != null) {
                throw new BarcodeConnectorException(
                        "The GS1 element string has the application identifier (%s) more than once"
                                .formatted(element.ai()));
            }
        }
        return elements;
    }

    /**
     * The encoded form of the elements, without the leading {@code FNC1}: the elements concatenated, with
     * {@code separator} after every element of variable length that another element follows.
     */
    public static String encode(List<Element> elements, char separator) {
        StringBuilder encoded = new StringBuilder();
        for (int i = 0; i < elements.size(); i++) {
            Element element = elements.get(i);
            encoded.append(element.ai()).append(element.data());
            if (i < elements.size() - 1 && predefinedLength(element.ai()) == 0) {
                encoded.append(separator);
            }
        }
        return encoded.toString();
    }

    /** The human-readable form of the elements, for example {@code (01)09501101530003(10)AB-123}. */
    public static String humanReadable(List<Element> elements) {
        StringBuilder text = new StringBuilder();
        for (Element element : elements) {
            text.append('(').append(element.ai()).append(')').append(element.data());
        }
        return text.toString();
    }

    /** The elements as a map from AI to data, in the order of the barcode. */
    public static Map<String, String> toMap(List<Element> elements) {
        Map<String, String> map = new LinkedHashMap<>();
        for (Element element : elements) {
            map.put(element.ai(), element.data());
        }
        return map;
    }

    private static List<Element> parseHumanReadable(String text) {
        List<Element> elements = new ArrayList<>();
        int position = 0;
        while (position < text.length()) {
            if (text.charAt(position) != '(') {
                throw new BarcodeConnectorException(
                        "The GS1 element string must be a sequence of '(AI)data' elements; position %d does not start"
                                        .formatted(position)
                                + " an element");
            }
            int close = text.indexOf(')', position);
            if (close < 0) {
                throw new BarcodeConnectorException(
                        "The application identifier at position %d of the GS1 element string has no ')'"
                                .formatted(position));
            }
            String ai = text.substring(position + 1, close);
            checkAi(ai, position + 1);
            int next = text.indexOf('(', close);
            String data = text.substring(close + 1, next < 0 ? text.length() : next);
            checkData(ai, data);
            elements.add(new Element(ai, data));
            position = next < 0 ? text.length() : next;
        }
        return elements;
    }

    private static List<Element> parseEncoded(String text) {
        List<Element> elements = new ArrayList<>();
        int position = 0;
        while (position < text.length()) {
            if (text.length() - position < 2) {
                throw new BarcodeConnectorException(
                        "The GS1 element string ends with an incomplete application identifier at position %d"
                                .formatted(position));
            }
            int prefix = prefix(text.substring(position, position + 2), position);
            int aiLength = AI_LENGTH[prefix];
            if (position + aiLength > text.length()) {
                throw new BarcodeConnectorException(
                        "The GS1 element string ends with an incomplete application identifier at position %d"
                                .formatted(position));
            }
            String ai = text.substring(position, position + aiLength);
            checkAi(ai, position);
            int end;
            int fixed = PREDEFINED_LENGTH[prefix];
            if (fixed > 0) {
                end = position + fixed;
                if (end > text.length()) {
                    throw new BarcodeConnectorException(
                            "The data of the application identifier (%s) must have %d characters, it has %d"
                                    .formatted(ai, fixed - aiLength, text.length() - position - aiLength));
                }
            } else {
                int separator = text.indexOf(GS, position);
                end = separator < 0 ? text.length() : separator;
            }
            String data = text.substring(position + aiLength, end);
            checkData(ai, data);
            elements.add(new Element(ai, data));
            position = end;
            if (position < text.length() && text.charAt(position) == GS) {
                position++;
                if (position == text.length()) {
                    throw new BarcodeConnectorException("The GS1 element string ends with a separator");
                }
            }
        }
        return elements;
    }

    private static int prefix(String twoChars, int position) {
        if (!isDigit(twoChars.charAt(0)) || !isDigit(twoChars.charAt(1))) {
            throw new BarcodeConnectorException(
                    "The GS1 element string has no application identifier at position %d: an AI is 2 to 4 digits"
                            .formatted(position));
        }
        int prefix = Integer.parseInt(twoChars);
        if (AI_LENGTH[prefix] == 0) {
            throw new BarcodeConnectorException(
                    "The GS1 element string has an application identifier starting with %s at position %d, which the GS1"
                                    .formatted(twoChars, position)
                            + " General Specifications do not assign");
        }
        return prefix;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    /** Checks an AI; a message never quotes the text, which is not yet validated, only its position. */
    private static void checkAi(String ai, int position) {
        if (ai.length() < 2 || ai.length() > 4 || !ai.chars().allMatch(c -> c >= '0' && c <= '9')) {
            throw new BarcodeConnectorException(
                    "The GS1 application identifier at position %d must have 2 to 4 digits".formatted(position));
        }
        int prefix = Integer.parseInt(ai.substring(0, 2));
        if (AI_LENGTH[prefix] == 0) {
            throw new BarcodeConnectorException(
                    "The GS1 application identifier (%s) is not assigned: the GS1 General Specifications assign no AI"
                                    .formatted(ai)
                            + " starting with " + ai.substring(0, 2));
        }
        if (ai.length() != AI_LENGTH[prefix]) {
            throw new BarcodeConnectorException(
                    "The GS1 application identifier (%s) must have %d digits: the AIs starting with %s have %d"
                            .formatted(ai, AI_LENGTH[prefix], ai.substring(0, 2), AI_LENGTH[prefix]));
        }
    }

    private static void checkData(String ai, String data) {
        if (data.isEmpty()) {
            throw new BarcodeConnectorException("The GS1 application identifier (%s) has no data".formatted(ai));
        }
        for (int i = 0; i < data.length(); i++) {
            char c = data.charAt(i);
            if (c < 0x21 || c > 0x7E) {
                throw new BarcodeConnectorException(
                        "The data of the GS1 application identifier (%s) has a character at position %d that GS1 does"
                                        .formatted(ai, i)
                                + " not allow (only printable ASCII without space)");
            }
        }
        int fixed = predefinedLength(ai);
        if (fixed > 0 && data.length() != fixed - ai.length()) {
            throw new BarcodeConnectorException(
                    "The data of the application identifier (%s) must have %d characters, it has %d"
                            .formatted(ai, fixed - ai.length(), data.length()));
        }
    }

    private static int predefinedLength(String ai) {
        return PREDEFINED_LENGTH[Integer.parseInt(ai.substring(0, 2))];
    }
}
