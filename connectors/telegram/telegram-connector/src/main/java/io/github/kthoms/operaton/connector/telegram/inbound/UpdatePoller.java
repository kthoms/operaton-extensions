/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram.inbound;

import io.github.kthoms.operaton.connector.telegram.TelegramBotConfig;
import io.github.kthoms.operaton.connector.telegram.TelegramClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Receives the updates of one bot with {@code getUpdates} (long polling) on a daemon thread and hands each to the
 * {@link UpdateDispatcher}.
 *
 * <p>The offset is advanced only past an update that was handled (or deliberately dropped), and Telegram forgets an
 * update only when a later {@code getUpdates} call carries a higher offset. So an update is never lost to a crash, and the
 * batch in flight at a crash is delivered again (handled by the dispatcher's memory of recent ids and, across restarts,
 * by the at-least-once contract). Failures never end the loop: a failed poll waits and retries with a growing backoff;
 * a temporary engine problem is retried until it passes; an update that fails for another reason is tried {@code
 * max-handling-attempts} times and then dropped with an ERROR log naming it, so that one bad update cannot block the
 * bot.
 */
public final class UpdatePoller {

    private static final Logger LOG = LoggerFactory.getLogger(UpdatePoller.class);

    private final String bot;
    private final TelegramClient client;
    private final UpdateDispatcher dispatcher;
    private final TelegramBotConfig config;
    private volatile Thread thread;
    private volatile boolean running;
    private volatile Long offset;

    public UpdatePoller(String bot, TelegramClient client, UpdateDispatcher dispatcher) {
        this.bot = bot;
        this.client = client;
        this.dispatcher = dispatcher;
        this.config = client.config();
    }

    /** Starts the polling thread; a second call is an error. */
    public synchronized void start() {
        if (thread != null) {
            throw new IllegalStateException("The poller of Telegram bot '" + bot + "' is already started"
                    + (running
                            ? ""
                            : " (an earlier stop() timed out and its thread is "
                                    + (thread.isAlive() ? "still running" : "ended, but was not stopped again") + ")"));
        }
        running = true;
        thread = new Thread(this::run, "telegram-poller-" + bot);
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * Stops the polling thread and waits for it, at most {@code timeout}.
     *
     * @return whether the thread ended in time; if not, the poller keeps the thread and {@link #start()} refuses, so
     *     that two pollers never run for one bot
     */
    public synchronized boolean stop(Duration timeout) {
        running = false;
        Thread t = thread;
        if (t == null) {
            return true;
        }
        t.interrupt();
        try {
            t.join(timeout.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        if (t.isAlive()) {
            // Keep the reference: a later start() must not run a second poller beside this one.
            return false;
        }
        thread = null;
        return true;
    }

    /** The offset the next poll sends, for tests and diagnostics. */
    public Long offset() {
        return offset;
    }

    private void run() {
        LOG.info("Telegram bot '{}': polling for updates", bot);
        Duration backoff = config.getRetryBackoff();
        boolean webhookCleared = false;
        while (running) {
            try {
                if (!webhookCleared) {
                    client.deleteWebhook();
                    webhookCleared = true;
                }
                List<Map<String, Object>> updates = client.getUpdates(offset, dispatcher.allowedUpdates());
                backoff = config.getRetryBackoff();
                if (updates.isEmpty() && config.getPollTimeout().isZero()) {
                    // A short poll (poll-timeout 0) that found nothing returns at once: wait before the next one, or
                    // the loop would call getUpdates without pause until the Bot API answers 429.
                    if (!pause(config.getRetryBackoff())) {
                        return;
                    }
                    continue;
                }
                for (Map<String, Object> update : updates) {
                    if (!running) {
                        return;
                    }
                    handle(update);
                    if (update.get("update_id") instanceof Number id) {
                        offset = id.longValue() + 1;
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException e) {
                if (!running) {
                    return;
                }
                LOG.error("Telegram bot '{}': polling failed ({}); retrying in {}", bot, e.getMessage(), backoff, e);
                if (!pause(backoff)) {
                    return;
                }
                backoff = grow(backoff);
            }
        }
    }

    /** Handles one update with the retry policy; returns normally when it was handled or dropped. */
    private void handle(Map<String, Object> update) throws InterruptedException {
        Duration backoff = config.getRetryBackoff();
        int attempts = 0;
        while (running) {
            try {
                dispatcher.handle(update);
                return;
            } catch (UpdateRejectedException e) {
                LOG.error(
                        "Telegram bot '{}': update {} cannot be handled and is dropped: {}",
                        bot,
                        update.get("update_id"),
                        e.getMessage(),
                        e);
                return;
            } catch (RuntimeException e) {
                if (UpdateDispatcher.isTransient(e)) {
                    LOG.warn(
                            "Telegram bot '{}': update {} could not be handled right now ({}); retrying in {}",
                            bot,
                            update.get("update_id"),
                            e.getClass().getSimpleName(),
                            backoff);
                } else {
                    attempts++;
                    if (attempts >= config.getMaxHandlingAttempts()) {
                        LOG.error(
                                "Telegram bot '{}': update {} failed {} times and is dropped",
                                bot,
                                update.get("update_id"),
                                attempts,
                                e);
                        return;
                    }
                    LOG.error(
                            "Telegram bot '{}': update {} failed (attempt {}/{}); retrying in {}",
                            bot,
                            update.get("update_id"),
                            attempts,
                            config.getMaxHandlingAttempts(),
                            backoff,
                            e);
                }
                if (!pause(backoff)) {
                    throw new InterruptedException("stopped while handling update " + update.get("update_id"));
                }
                backoff = grow(backoff);
            }
        }
        throw new InterruptedException("stopped while handling update " + update.get("update_id"));
    }

    private boolean pause(Duration duration) {
        try {
            Thread.sleep(duration.toMillis());
            return running;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private Duration grow(Duration current) {
        Duration doubled = current.multipliedBy(2);
        return doubled.compareTo(config.getMaxRetryBackoff()) > 0 ? config.getMaxRetryBackoff() : doubled;
    }
}
