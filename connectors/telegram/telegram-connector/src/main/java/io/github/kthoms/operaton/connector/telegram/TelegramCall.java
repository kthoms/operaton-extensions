/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import java.util.Map;
import java.util.Set;

/**
 * A validated call: the operation, the Bot API fields in the order they are sent, an optional file to upload and the
 * failures that become BPMN errors. Built by {@link TelegramParams}.
 *
 * @param operation what to call
 * @param bot the name of the bot, {@code null} for the default
 * @param fields the Bot API parameters as JSON values (without the file)
 * @param upload the file to upload as multipart, {@code null} when the call is plain JSON
 * @param bpmnErrorOn the failures that are thrown as a BPMN error
 */
public record TelegramCall(
        TelegramOperation operation,
        String bot,
        Map<String, Object> fields,
        Upload upload,
        Set<TelegramErrorKind> bpmnErrorOn) {

    /**
     * A file sent as multipart form data.
     *
     * @param field the form field ({@code document} or {@code photo})
     * @param content the file's bytes
     * @param fileName the file name Telegram shows
     * @param contentType the media type of the file
     */
    public record Upload(String field, byte[] content, String fileName, String contentType) {}
}
