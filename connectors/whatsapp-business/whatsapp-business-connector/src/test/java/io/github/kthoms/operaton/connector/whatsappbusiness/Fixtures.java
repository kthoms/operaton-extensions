/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness;

/**
 * Webhook deliveries in the shape documented for the WhatsApp Business Cloud API
 * (https://developers.facebook.com/docs/whatsapp/cloud-api/webhooks/payload-examples). Throwaway numbers and ids.
 */
final class Fixtures {

    static final String PHONE = "491701234567";

    private Fixtures() {}

    private static String wrap(String valueBody) {
        return "{\"object\":\"whatsapp_business_account\",\"entry\":[{\"id\":\"102290129340398\",\"changes\":[{\"field\":"
                + "\"messages\",\"value\":{\"messaging_product\":\"whatsapp\",\"metadata\":{\"display_phone_number\":"
                + "\"15550783881\",\"phone_number_id\":\"" + AbstractWhatsappTest.PHONE_NUMBER_ID + "\"},"
                + valueBody + "}}]}]}";
    }

    static String buttonReply(String from, String id, String payload, String text, String contextId, long ts) {
        return wrap(
                "\"contacts\":[{\"profile\":{\"name\":\"Ada\"},\"wa_id\":\"" + from + "\"}],\"messages\":[{\"from\":\""
                        + from + "\",\"id\":\"" + id + "\",\"timestamp\":\"" + ts
                        + "\",\"type\":\"button\",\"context\":{\"from\":"
                        + "\"15550783881\",\"id\":\"" + contextId + "\"},\"button\":{\"payload\":\"" + payload
                        + "\",\"text\":\""
                        + text + "\"}}]");
    }

    static String textReply(String from, String id, String body, long ts) {
        return wrap("\"messages\":[{\"from\":\"" + from + "\",\"id\":\"" + id + "\",\"timestamp\":\"" + ts
                + "\",\"type\":\"text\",\"text\":{\"body\":\"" + body + "\"}}]");
    }

    static String interactiveReply(String from, String id, String choiceId, String title, long ts) {
        return wrap("\"messages\":[{\"from\":\"" + from + "\",\"id\":\"" + id + "\",\"timestamp\":\"" + ts
                + "\",\"type\":\"interactive\",\"interactive\":{\"type\":\"button_reply\",\"button_reply\":{\"id\":\""
                + choiceId + "\",\"title\":\"" + title + "\"}}}]");
    }

    static String imageReply(String from, String id, long ts) {
        return wrap("\"messages\":[{\"from\":\"" + from + "\",\"id\":\"" + id + "\",\"timestamp\":\"" + ts
                + "\",\"type\":\"image\",\"image\":{\"id\":\"media-1\",\"mime_type\":\"image/jpeg\"}}]");
    }

    static String status(String messageId, String status, String recipient, long ts) {
        return wrap("\"statuses\":[{\"id\":\"" + messageId + "\",\"status\":\"" + status + "\",\"timestamp\":\"" + ts
                + "\",\"recipient_id\":\"" + recipient + "\"}]");
    }

    static String failedStatus(String messageId, String recipient, long ts) {
        return wrap("\"statuses\":[{\"id\":\"" + messageId + "\",\"status\":\"failed\",\"timestamp\":\"" + ts
                + "\",\"recipient_id\":\"" + recipient + "\",\"errors\":[{\"code\":131026,\"title\":\"Message"
                + " undeliverable\"}]}]");
    }

    /** A delivery for another phone number of the same app. */
    static String otherNumber(String from, String id, long ts) {
        return textReply(from, id, "hi", ts).replace(AbstractWhatsappTest.PHONE_NUMBER_ID, "999999999999999");
    }

    /** The same delivery without the {@code metadata} object. */
    static String withoutMetadata(String delivery) {
        String stripped = delivery.replaceAll("\"metadata\":\\{[^}]*\\},", "");
        if (stripped.equals(delivery)) {
            throw new IllegalArgumentException("the delivery has no metadata to remove");
        }
        return stripped;
    }

    /** The same delivery with a {@code metadata} object that carries no {@code phone_number_id}. */
    static String withoutPhoneNumberId(String delivery) {
        String stripped =
                delivery.replace("\"phone_number_id\":\"" + AbstractWhatsappTest.PHONE_NUMBER_ID + "\"", "\"x\":1");
        if (stripped.equals(delivery)) {
            throw new IllegalArgumentException("the delivery has no phone_number_id to remove");
        }
        return stripped;
    }
}
