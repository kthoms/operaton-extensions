/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mail.inbound;

import io.github.kthoms.operaton.connector.mail.dto.Attachment;
import io.github.kthoms.operaton.connector.mail.dto.Mail;
import io.github.kthoms.operaton.connector.mail.internal.LongText;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;

/**
 * The process variables created from a received mail. With the default prefix {@code mail}: {@code mailFrom} (display
 * form), {@code mailFromAddress}, {@code mailTo}, {@code mailCc}, {@code mailSubject}, {@code mailText}, {@code
 * mailHtml}, {@code mailMessageId}, {@code mailReceivedDate}, {@code mailAttachmentCount} and one file variable
 * {@code mailAttachment1}, {@code mailAttachment2}, ... per attachment. Variables without a value are not set. A text
 * longer than the string-variable-limit (the engine stores a string variable in at most 2000 characters on Oracle
 * and 4000 on the other databases) becomes a JSON object value that reads back as the same {@code String}; a mail
 * is never refused for its length.
 */
public final class MailVariables {

    private MailVariables() {}

    /**
     * @param limit the longest text stored as a string variable, 1 to 4000
     * @param configuration the engine's configuration, asked only when a text is over the limit, to tell whether the
     *     engine can store a JSON object value
     */
    public static Map<String, Object> from(
            Mail mail, String prefix, int limit, Supplier<ProcessEngineConfigurationImpl> configuration) {
        LongText.checkLimit(limit);
        Map<String, Object> variables = new HashMap<>();
        put(variables, prefix + "From", text(mail.getFrom(), limit, configuration));
        put(variables, prefix + "FromAddress", text(mail.getFromAddress(), limit, configuration));
        put(variables, prefix + "To", text(mail.getTo(), limit, configuration));
        put(variables, prefix + "Cc", text(mail.getCc(), limit, configuration));
        put(variables, prefix + "Subject", text(mail.getSubject(), limit, configuration));
        put(variables, prefix + "Text", text(mail.getText(), limit, configuration));
        put(variables, prefix + "Html", text(mail.getHtml(), limit, configuration));
        put(variables, prefix + "MessageId", text(mail.getMessageId(), limit, configuration));
        put(variables, prefix + "ReceivedDate", mail.getReceivedDate());
        List<Attachment> attachments = mail.getAttachments();
        variables.put(prefix + "AttachmentCount", attachments.size());
        for (int i = 0; i < attachments.size(); i++) {
            Attachment attachment = attachments.get(i);
            FileValue file = Variables.fileValue(attachment.getFileName())
                    .file(attachment.getContent())
                    .mimeType(attachment.getContentType())
                    .create();
            variables.put(prefix + "Attachment" + (i + 1), file);
        }
        return variables;
    }

    private static Object text(String text, int limit, Supplier<ProcessEngineConfigurationImpl> configuration) {
        if (text == null || text.length() <= limit) {
            return text;
        }
        return LongText.textValue(text, limit, configuration.get());
    }

    private static void put(Map<String, Object> variables, String name, Object value) {
        if (value != null) {
            variables.put(name, value);
        }
    }
}
