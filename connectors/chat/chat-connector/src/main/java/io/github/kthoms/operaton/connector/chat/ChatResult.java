/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

/**
 * What the chat system answered after accepting a message.
 *
 * @param ok always {@code true}: a rejected message is an exception, never a result
 * @param messageId the id of the posted message: the Slack {@code ts} or the Mattermost post id;
 *     {@code null} for webhooks, which return none
 * @param threadId the id to pass as {@code threadId} to reply to this message: the parent's id when
 *     the message was itself a reply, else its own id; {@code null} for webhooks
 * @param channel the channel the message went to as the provider reports it (Slack channel id,
 *     Mattermost channel id); the requested channel for webhooks, {@code null} when none was named
 * @param status the HTTP status of the provider's answer
 * @param provider the provider id, for example {@code slack-api}
 * @param responseBody the provider's answer, whole (the transport reads at most 1 MiB); may be empty. The
 *     delegate stores it with the other results, as a JSON object value when it is longer than the
 *     string-variable-limit; the connector's result carries it cut to that limit
 */
public record ChatResult(
        boolean ok,
        String messageId,
        String threadId,
        String channel,
        int status,
        String provider,
        String responseBody) {}
