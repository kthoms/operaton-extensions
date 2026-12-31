/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify.delegate;

import io.github.kthoms.operaton.connector.shopify.ShopifyClient;
import io.github.kthoms.operaton.connector.shopify.ShopifyRegistry;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The {@link JavaDelegate} alternative to the {@code shopify} connector. It takes the same parameters,
 * read from the service task's <em>input parameters</em> ({@code operaton:inputOutput}) and the local
 * variables (only those of its operation; the others are left alone), and writes the results as process
 * variables named {@code <resultPrefix><Name>} (default prefix {@code shopify}): {@code shopifyOk}, {@code
 * shopifyId}, {@code shopifyOrderJson}, {@code shopifyOrdersJson}, {@code shopifyOrderCount} and so on, per
 * operation as documented in the README.
 *
 * <p>Lists and maps of the result ({@code order}, {@code orders}) are not stored as variables (an untyped map
 * would be stored Java-serialized, a binary value that REST clients and Cockpit cannot read): use the {@code
 * ...Json} variants. Every value passes through {@link LongText}: a text longer than the shop's {@code
 * string-variable-limit} (default 2000) is stored as a JSON object value, which needs Spin JSON in the engine
 * and reads back as the same {@code String}. An operation that changes Shopify echoes a global id of up to
 * 100 characters: with a string-variable-limit below that it is refused before the call on an engine without
 * a JSON serializer, because a failure to store the result after the change would make every retry repeat it.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The no-argument
 * constructor finds the shops through the engine that runs the task.
 */
public class ShopifyDelegate implements JavaDelegate {

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

    private final ShopifyRegistry registry;
    private final String fixedOperation;

    /** Finds the shops through the engine that runs the task. */
    public ShopifyDelegate() {
        this(null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public ShopifyDelegate(ShopifyRegistry registry) {
        this(registry, null);
    }

    /** A delegate that runs one operation only; {@code fixedOperation} {@code null} reads it from the inputs. */
    ShopifyDelegate(ShopifyRegistry registry, String fixedOperation) {
        this.registry = registry;
        this.fixedOperation = fixedOperation;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> locals = execution.getVariablesLocal();
        Map<String, Object> parameters = ShopifyClient.delegateParameters(locals, fixedOperation);
        ShopifyRegistry shops = registry != null ? registry : ShopifyRegistry.current();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        Object shop = parameters.get("shop");
        int limit = shops.shop(shop == null ? null : shop.toString()).stringVariableLimit();
        // the result prefix is resolved before the call: a bad value must fail the task before Shopify changes
        Object configured = locals.get(RESULT_PREFIX);
        String prefix = configured == null || configured.toString().isBlank()
                ? defaultPrefix()
                : configured.toString().trim();
        int writeResultLength = ShopifyClient.writeResultLength(parameters);
        if (writeResultLength > limit) {
            // a changing operation whose result texts may not fit a string variable: find out that the engine
            // cannot store them now, not after Shopify applied the change, because the job retry would repeat it
            LongText.requireStorable(
                    configuration,
                    ShopifyClient.operationId(parameters),
                    "the result holds a text of up to " + writeResultLength
                            + " characters and the string-variable-limit is only " + limit,
                    writeResultLength);
        }
        Map<String, Object> result = shops.execute(parameters, false);
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            if (entry.getValue() instanceof Map || entry.getValue() instanceof Iterable) {
                continue;
            }
            execution.setVariable(
                    prefix
                            + entry.getKey().substring(0, 1).toUpperCase(Locale.ROOT)
                            + entry.getKey().substring(1),
                    LongText.value(entry.getValue(), limit, configuration));
        }
    }

    /** The prefix of the result variables when the task gives none. */
    String defaultPrefix() {
        return "shopify";
    }
}
