/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.delegate;

import io.github.kthoms.operaton.connector.whatsappbusiness.WhatsappAccount;
import io.github.kthoms.operaton.connector.whatsappbusiness.WhatsappActions;
import io.github.kthoms.operaton.connector.whatsappbusiness.WhatsappBusinessException;
import io.github.kthoms.operaton.connector.whatsappbusiness.internal.DefaultIdempotencyKey;
import io.github.kthoms.operaton.connector.whatsappbusiness.internal.LongText;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link JavaDelegate} alternative to the {@code whatsapp-business-send} connector. It takes the same parameters,
 * read from the service task's <em>input parameters</em> ({@code operaton:inputOutput}), and writes the results as
 * process variables named {@code <resultPrefix><Name>} (default prefix {@code whatsapp}): {@code whatsappMessageId},
 * {@code whatsappRecipient}, {@code whatsappMessageStatus}. A result the confirmation did not carry stays unset.
 *
 * <p>Unless {@code idempotencyKey} is given, the key is derived from the job (or the activity instance) that runs the
 * step, see {@link DefaultIdempotencyKey}: a job retry of the same step sends nothing twice, and a loop, a
 * multi-instance step, a called process or several process instances continued by one job send every message.
 * Stateless and therefore safe as a singleton bean or when instantiated per class name; the no-argument constructor
 * finds the account through the engine that runs the task.
 */
public class WhatsappDelegate implements JavaDelegate {

    private static final Logger LOG = LoggerFactory.getLogger(WhatsappDelegate.class);

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

    /** Local variable names that are never read as input, in lower case: credentials and endpoints are configuration. */
    private static final Set<String> REFUSED_NAMES = Set.of(
            "token",
            "accesstoken",
            "password",
            "secret",
            "appsecret",
            "url",
            "baseurl",
            "phonenumberid",
            "apiversion",
            "webhookverifytoken");

    private static final Set<String> READ = Set.of(
            "to",
            "template",
            "language",
            "bodyParameters",
            "headerParameters",
            "quickReplyPayloads",
            "text",
            "previewUrl",
            "idempotencyKey",
            "bpmnErrorOn",
            RESULT_PREFIX);

    private final WhatsappAccount account;

    /** Finds the account through the engine that runs the task. */
    public WhatsappDelegate() {
        this(null);
    }

    /** Uses the given account, for example the Spring bean. */
    public WhatsappDelegate(WhatsappAccount account) {
        this.account = account;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> locals = execution.getVariablesLocal();
        Map<String, Object> parameters = new HashMap<>();
        for (Map.Entry<String, Object> local : locals.entrySet()) {
            if (REFUSED_NAMES.contains(local.getKey().toLowerCase(Locale.ROOT))) {
                throw new WhatsappBusinessException(
                        "whatsapp-business: the local variable '" + local.getKey()
                                + "' is refused as input: credentials and endpoints are set in the configuration, never per call");
            }
            if (READ.contains(local.getKey())) {
                parameters.put(local.getKey(), local.getValue());
            }
        }
        WhatsappAccount whatsapp = account != null ? account : WhatsappAccount.current();
        if (parameters.get("idempotencyKey") == null) {
            parameters.put("idempotencyKey", whatsapp.idempotencyKeys().of(execution));
        }
        int limit = whatsapp.stringVariableLimit();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        Map<String, Object> result = WhatsappActions.execute(whatsapp, parameters, false, Set.of(RESULT_PREFIX));
        Object configured = parameters.get(RESULT_PREFIX);
        String prefix = configured == null || configured.toString().isBlank()
                ? "whatsapp"
                : configured.toString().trim();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            if (entry.getValue() == null) {
                continue; // ERR-9: confirmed by WhatsApp but not readable: the variable stays unset
            }
            String name = prefix
                    + entry.getKey().substring(0, 1).toUpperCase(Locale.ROOT)
                    + entry.getKey().substring(1);
            Object value;
            try {
                value = LongText.value(entry.getValue(), limit, configuration);
            } catch (LongText.MissingSerializerException e) {
                // ERR-9: WhatsApp accepted the message, failing now would make the job retry resend it
                LOG.warn(
                        "WhatsApp Business accepted the message but the result variable '{}' cannot be stored: {}"
                                + " Leaving it unset.",
                        name,
                        e.getMessage());
                continue;
            }
            execution.setVariable(name, value);
        }
    }
}
