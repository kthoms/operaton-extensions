/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.s3.delegate;

import io.github.kthoms.operaton.connector.s3.S3ConnectorException;
import io.github.kthoms.operaton.connector.s3.S3Download;
import io.github.kthoms.operaton.connector.s3.S3StoreRegistry;
import io.github.kthoms.operaton.connector.s3.internal.LongText;
import io.github.kthoms.operaton.connector.s3.internal.S3Action;
import io.github.kthoms.operaton.connector.s3.internal.S3Params;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * Base of the S3 delegates, the {@link JavaDelegate} alternative to the connectors. They take the
 * same parameters as the connector of the same name, read from the service task's <em>input
 * parameters</em> ({@code operaton:inputOutput}), and write the response parameters as process
 * variables named {@code <resultPrefix><Name>} (default prefix {@code s3}, so {@code s3Etag},
 * {@code s3VersionId}, ...). Only text, number and boolean results become variables; lists and maps
 * are available as their {@code ...Json} text. A text longer than the registry's {@code
 * string-variable-limit} (default 2000: a string variable is stored in at most 2000 characters on
 * Oracle and 4000 on the other databases) is stored as a JSON object value that reads back as the same
 * {@code String}; that needs Spin JSON in the engine. An operation that changes S3 (put, copy, delete) is
 * refused before the call when its result might exceed the limit and the engine has no JSON serializer,
 * because a failure to store the result after S3 applied the change would make every job retry repeat it.
 *
 * <p>Two parameters exist only for delegates, because a delegate can use typed variables directly:
 * {@code contentVariable} (put: the variable to upload, a file variable keeps its file name and
 * content type) and {@code targetVariable} (get: the file variable that receives the object,
 * default {@code <resultPrefix>Content}).
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The
 * no-argument constructor finds the stores through the engine that runs the task.
 */
public abstract class AbstractS3Delegate implements JavaDelegate {

    /**
     * The longest text a change returns: an object key (at most 1024 bytes,
     * https://docs.aws.amazon.com/AmazonS3/latest/userguide/object-keys.html) or a version id (opaque, at most
     * 1024 bytes). Bucket names and ETags are shorter.
     */
    private static final int LONGEST_WRITE_RESULT = 1024;

    private final S3Action action;
    private final S3StoreRegistry registry;

    protected AbstractS3Delegate(S3Action action, S3StoreRegistry registry) {
        this.action = action;
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> locals = execution.getVariablesLocal();
        // a delegate reads only the parameters of its operation; other local variables belong to the modeller,
        // except credentials and endpoints, which are refused by name (case-insensitively)
        new S3Params(action.id(), locals).rejectConnectionSettings();
        Map<String, Object> parameters = new HashMap<>();
        for (Map.Entry<String, Object> local : locals.entrySet()) {
            if (action.parameterNames().contains(local.getKey())) {
                parameters.put(local.getKey(), local.getValue());
            }
        }
        String contentVariable = text(locals.get("contentVariable"));
        if (contentVariable != null) {
            TypedValue typed = execution.getVariableTyped(contentVariable);
            if (typed == null) {
                throw new S3ConnectorException(action.id() + ": the content variable '" + contentVariable
                        + "' does not exist in " + execution.getId());
            }
            parameters.put("content", typed instanceof FileValue ? typed : typed.getValue());
        }
        S3StoreRegistry stores = registry != null ? registry : S3StoreRegistry.current();
        int limit = stores.stringVariableLimit();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        if (action.changesS3() && LONGEST_WRITE_RESULT > limit) {
            LongText.requireStorable(
                    configuration,
                    action.id(),
                    "the result holds object keys and version ids of up to " + LONGEST_WRITE_RESULT
                            + " characters and the string-variable-limit is only " + limit,
                    LONGEST_WRITE_RESULT);
        }
        Map<String, Object> result = action.execute(stores, parameters);

        String prefix = text(locals.get("resultPrefix")) != null ? text(locals.get("resultPrefix")) : "s3";
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            Object value = entry.getValue();
            if (value instanceof S3Download download) {
                String target = text(locals.get("targetVariable")) != null
                        ? text(locals.get("targetVariable"))
                        : prefix + "Content";
                execution.setVariable(target, download.getFileValue());
            } else if (value == null
                    || value instanceof CharSequence
                    || value instanceof Number
                    || value instanceof Boolean) {
                execution.setVariable(
                        variableName(prefix, entry.getKey()), LongText.value(value, limit, configuration));
            }
        }
    }

    private static String variableName(String prefix, String name) {
        return prefix + name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1);
    }

    private static String text(Object value) {
        return value == null || value.toString().isBlank() ? null : value.toString();
    }
}
