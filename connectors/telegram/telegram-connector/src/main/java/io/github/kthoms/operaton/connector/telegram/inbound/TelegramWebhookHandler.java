/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram.inbound;

import io.github.kthoms.operaton.connector.telegram.TelegramException;
import io.github.kthoms.operaton.connector.telegram.internal.Json;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Handles the requests Telegram posts to a webhook endpoint for one bot: checks the secret token header, parses the
 * update and hands it to the {@link UpdateDispatcher}. Framework neutral; the Spring Boot starter exposes it as a servlet
 * endpoint, any other web layer can call {@link #handle(String, byte[])}.
 *
 * <p>The answer decides what Telegram does: 2xx means "delivered" (also for an update that was dropped for good, so that
 * Telegram stops resending it), anything else makes Telegram retry. Therefore a temporary engine problem and any
 * unexpected failure answer 503 and 500 (the update is retried and not remembered as handled), a wrong secret answers 401
 * and a body that is not an update answers 400. Thread-safe.
 */
public final class TelegramWebhookHandler {

    /** The header in which Telegram sends the secret token set with {@code setWebhook}. */
    public static final String SECRET_HEADER = "X-Telegram-Bot-Api-Secret-Token";

    /** The largest request body accepted: a Telegram update is a few kilobytes. */
    public static final int MAX_BODY_BYTES = 1024 * 1024;

    /**
     * The answer to send.
     *
     * @param status the HTTP status
     * @param message a short text for the body, free of secrets
     */
    public record Response(int status, String message) {}

    private static final Logger LOG = LoggerFactory.getLogger(TelegramWebhookHandler.class);

    private final String bot;
    private final byte[] secret;
    private final UpdateDispatcher dispatcher;

    public TelegramWebhookHandler(String bot, String secretToken, UpdateDispatcher dispatcher) {
        if (secretToken == null || secretToken.isBlank()) {
            throw new TelegramException("Telegram bot '" + bot + "': a webhook handler needs a secret token");
        }
        this.bot = bot;
        this.secret = secretToken.getBytes(StandardCharsets.UTF_8);
        this.dispatcher = dispatcher;
    }

    /** The update types to ask Telegram for when registering the webhook. */
    public List<String> allowedUpdates() {
        return dispatcher.allowedUpdates();
    }

    /**
     * Handles one delivery. Never throws: every failure is a {@link Response}.
     *
     * @param secretHeader the value of the {@value #SECRET_HEADER} header, {@code null} when absent
     * @param body the request body
     */
    public Response handle(String secretHeader, byte[] body) {
        if (secretHeader == null || !MessageDigest.isEqual(secretHeader.getBytes(StandardCharsets.UTF_8), secret)) {
            LOG.warn("Telegram bot '{}': webhook request with a missing or wrong secret token refused", bot);
            return new Response(401, "invalid secret token");
        }
        if (body.length > MAX_BODY_BYTES) {
            LOG.warn("Telegram bot '{}': webhook request of {} bytes refused", bot, body.length);
            return new Response(413, "body too large");
        }
        Map<String, Object> update;
        try {
            update = Json.readObject(new String(body, StandardCharsets.UTF_8));
        } catch (TelegramException e) {
            LOG.warn("Telegram bot '{}': webhook request is not a JSON object: {}", bot, e.getMessage());
            return new Response(400, "the body is not a JSON object");
        }
        try {
            UpdateDispatcher.Outcome outcome = dispatcher.handle(update);
            return new Response(200, outcome.name());
        } catch (UpdateRejectedException e) {
            // acknowledged so that Telegram stops resending an update that can never be handled
            LOG.error("Telegram bot '{}': webhook update cannot be handled and is dropped: {}", bot, e.getMessage(), e);
            return new Response(200, "REJECTED");
        } catch (RuntimeException e) {
            if (UpdateDispatcher.isTransient(e)) {
                LOG.warn(
                        "Telegram bot '{}': webhook update could not be handled right now: {}",
                        bot,
                        e.getClass().getSimpleName());
                return new Response(503, "temporarily unavailable, retry");
            }
            LOG.error("Telegram bot '{}': webhook update failed", bot, e);
            return new Response(500, "update failed");
        }
    }
}
