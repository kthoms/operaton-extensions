/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.airtable.delegate;

import io.github.kthoms.operaton.connector.airtable.AirtableClient;
import io.github.kthoms.operaton.connector.airtable.AirtableRegistry;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The {@link JavaDelegate} alternative to the {@code airtable} connector. It takes the same
 * parameters, read from the service task's <em>input parameters</em> ({@code operaton:inputOutput})
 * and the local variables, and writes the results as process variables named {@code
 * <resultPrefix><Name>} (default prefix {@code airtable}): {@code airtableOk}, {@code
 * airtableRecordId}, {@code airtableCreated}, {@code airtableFieldsJson}, {@code
 * airtableRecordsJson}, {@code airtableRecordCount} and so on, per operation as documented in
 * the README.
 *
 * <p>Lists and maps of the result ({@code fields}, {@code records}, {@code recordIds}) are not stored as
 * variables (an untyped map would be stored Java-serialized, a binary value that REST clients and Cockpit
 * cannot read): use the {@code ...Json} variants. Every value passes through {@link LongText}: a text
 * longer than the account's {@code string-variable-limit} (default 2000) is stored as a JSON object
 * value, which needs Spin JSON in the engine and reads back as the same {@code String}. An operation that
 * changes Airtable ({@code create}, {@code update}, {@code upsert}, {@code delete}) echoes up to 10 record
 * ids as JSON text of up to 201 characters: with a string-variable-limit below that it is refused before
 * the call on an engine without a JSON serializer, because a failure to store the result after the change
 * would make every retry repeat it.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The
 * no-argument constructor finds the accounts through the engine that runs the task.
 */
public class AirtableDelegate implements JavaDelegate {

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

    /** The result keys that hold a list or map (possibly {@code null}): stored only as their {@code ...Json} text. */
    private static final Set<String> NOT_STORED =
            Set.of("fields", "records", "recordIds", "createdRecordIds", "updatedRecordIds");

    private final AirtableRegistry registry;

    /** Finds the accounts through the engine that runs the task. */
    public AirtableDelegate() {
        this(null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public AirtableDelegate(AirtableRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>(execution.getVariablesLocal());
        AirtableRegistry accounts = registry != null ? registry : AirtableRegistry.current();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        Object account = parameters.get("account");
        int limit =
                accounts.account(account == null ? null : account.toString()).stringVariableLimit();
        // the operation is resolved by the client's own parser (whitespace is ignored there too)
        int writeResultLength = AirtableClient.writeResultLength(parameters);
        if (writeResultLength > limit) {
            // a changing operation whose result texts may not fit a string variable: find out that the
            // engine cannot store them now, not after Airtable applied the change, because the job retry
            // would repeat the change
            LongText.requireStorable(
                    configuration,
                    AirtableClient.operationId(parameters),
                    "the result holds a text of " + writeResultLength
                            + " characters and the string-variable-limit is only " + limit,
                    writeResultLength);
        }
        Map<String, Object> result = accounts.execute(parameters, false);

        Object configured = parameters.get(RESULT_PREFIX);
        String prefix = configured == null || configured.toString().isBlank()
                ? "airtable"
                : configured.toString().trim();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            if (NOT_STORED.contains(entry.getKey())
                    || entry.getValue() instanceof Map
                    || entry.getValue() instanceof Iterable) {
                continue;
            }
            execution.setVariable(
                    prefix
                            + entry.getKey().substring(0, 1).toUpperCase(Locale.ROOT)
                            + entry.getKey().substring(1),
                    LongText.value(entry.getValue(), limit, configuration));
        }
    }
}
