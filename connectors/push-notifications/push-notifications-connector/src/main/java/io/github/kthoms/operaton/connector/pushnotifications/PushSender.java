/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends one {@link PushMessage} to every device token of it, one provider request per token, and collects a {@link
 * TokenResult} each.
 *
 * <p>Invalid tokens are results. Any other failure fails the call (and so the job) only while no token has been
 * accepted: a retry then sends nothing twice. After a token was accepted, any failure (a provider failure or any other
 * runtime exception, such as a signing failure) is recorded for its token as {@link TokenResult.Status#FAILED}, the
 * remaining tokens are marked {@link TokenResult.Status#NOT_ATTEMPTED}, and the call returns, because failing the job
 * would send the notification again to the tokens that already got it. No collapse key is set unless the message
 * carries one: providers keep only a few pending collapse keys per device, so an implicit one could drop
 * notifications of an offline device.
 *
 * <p>Stateless apart from the registry, so safe under the job executor.
 */
public final class PushSender {

    private static final Logger LOG = LoggerFactory.getLogger(PushSender.class);

    private final PushRegistry registry;

    public PushSender(PushRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    /**
     * What happened to a message.
     *
     * @param config the provider configuration used
     * @param provider the provider id
     * @param results one result per token, in the order of the message
     */
    public record Dispatch(String config, String provider, List<TokenResult> results) {

        /** The tokens with the given status. */
        public List<String> tokens(TokenResult.Status... statuses) {
            List<String> tokens = new ArrayList<>();
            for (TokenResult result : results) {
                for (TokenResult.Status status : statuses) {
                    if (result.status() == status) {
                        tokens.add(result.token());
                    }
                }
            }
            return tokens;
        }

        /**
         * The dispatch as result values: config, provider, sentCount, invalidCount, failedCount, results (a list of
         * maps), invalidTokens and failedTokens (lists of tokens, ArrayLists so they are serialisable).
         */
        public Map<String, Object> toMap() {
            Map<String, Object> values = new LinkedHashMap<>();
            values.put("config", config);
            values.put("provider", provider);
            values.put("sentCount", tokens(TokenResult.Status.SENT).size());
            values.put("invalidCount", tokens(TokenResult.Status.INVALID_TOKEN).size());
            values.put(
                    "failedCount",
                    tokens(TokenResult.Status.FAILED, TokenResult.Status.NOT_ATTEMPTED)
                            .size());
            List<Object> maps = new ArrayList<>();
            results.forEach(result -> maps.add(new LinkedHashMap<>(result.toMap())));
            values.put("results", maps);
            values.put("invalidTokens", new ArrayList<>(tokens(TokenResult.Status.INVALID_TOKEN)));
            values.put(
                    "failedTokens",
                    new ArrayList<>(tokens(TokenResult.Status.FAILED, TokenResult.Status.NOT_ATTEMPTED)));
            return values;
        }
    }

    /**
     * Sends {@code message}.
     *
     * @throws PushNotificationsException for invalid input; {@link PushSendException} for a provider failure before
     *     any token was accepted
     */
    public Dispatch send(PushMessage message) {
        Objects.requireNonNull(message, "message");
        PushRegistry.Entry entry = registry.entry(message.config(), message.provider());
        entry.provider().validate(message);
        CallBudget budget = CallBudget.starting(entry.config().getMaxCallDuration());
        List<TokenResult> results = new ArrayList<>();
        int accepted = 0;
        for (String token : message.tokens()) {
            if (results.stream().anyMatch(r -> r.status() == TokenResult.Status.FAILED)) {
                results.add(TokenResult.notAttempted(token));
                continue;
            }
            try {
                TokenResult result = entry.provider().send(message, token, budget);
                if (result.status() == TokenResult.Status.SENT) {
                    accepted++;
                }
                results.add(result);
            } catch (PushSendException e) {
                if (accepted == 0) {
                    throw e;
                }
                LOG.error(
                        "Push provider '{}' failed after {} token(s) were accepted; the remaining tokens are"
                                + " reported as failed or not attempted instead of failing the job, whose retry"
                                + " would notify the accepted tokens again",
                        entry.name(),
                        accepted,
                        e);
                results.add(TokenResult.failed(
                        token,
                        e.getHttpStatus() > 0 ? "HTTP_" + e.getHttpStatus() : "ERROR",
                        e.getMessage(),
                        e.isRetryable()));
            } catch (RuntimeException e) {
                if (accepted == 0) {
                    throw e;
                }
                LOG.error(
                        "Push provider '{}' failed unexpectedly after {} token(s) were accepted; the remaining"
                                + " tokens are reported as failed or not attempted instead of failing the job, whose"
                                + " retry would notify the accepted tokens again",
                        entry.name(),
                        accepted,
                        e);
                results.add(TokenResult.failed(
                        token, "ERROR", "unexpected failure: " + e.getClass().getSimpleName(), false));
            }
        }
        LOG.debug(
                "Push notification via '{}': {} of {} token(s) accepted",
                entry.name(),
                accepted,
                message.tokens().size());
        return new Dispatch(entry.name(), entry.provider().id(), results);
    }
}
