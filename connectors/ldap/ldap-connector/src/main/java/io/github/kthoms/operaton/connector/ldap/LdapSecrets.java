/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * Where a connector gets a secret (a password) from without the secret becoming a variable of its own.
 *
 * <p>A password should come from a <b>transient</b> process variable (never persisted nor historised). A plain input
 * such as {@code <inputParameter name="password">${pw}</inputParameter>} is evaluated into the connector's own scope,
 * which is not written to history either, but it cannot tell a transient source from a persistent one. The inputs
 * {@code passwordVariable}, {@code secretAttributes} and {@code replaceSecrets} take the <em>name</em> of a variable
 * instead; the connector reads the value itself and <b>refuses a variable that is not transient</b>, so a persistent
 * copy of the secret cannot be used by accident.
 */
@FunctionalInterface
public interface LdapSecrets {

    /**
     * The value of the transient variable {@code variableName} of the running activity.
     *
     * @throws LdapConnectorException if there is no such variable, it is not transient, or no activity is running
     */
    String secret(String variableName);

    /** Reads transient variables of the activity that is executing the connector. */
    LdapSecrets FROM_EXECUTION = variableName -> {
        BpmnExecutionContext context;
        try {
            context = Context.getBpmnExecutionContext();
        } catch (IllegalStateException e) {
            // outside a command some Operaton versions throw instead of returning null
            context = null;
        }
        ExecutionEntity execution = context == null ? null : context.getExecution();
        if (execution == null) {
            throw new LdapConnectorException("Secret variable '" + variableName
                    + "' can only be read while a service task of a process instance is executing");
        }
        TypedValue value = execution.getVariableTyped(variableName, false);
        if (value == null || value.getValue() == null) {
            throw new LdapConnectorException(
                    "Secret variable '" + variableName + "' does not exist or is null in activity '"
                            + execution.getCurrentActivityId() + "'; pass it as a transient variable");
        }
        if (!value.isTransient()) {
            throw new LdapConnectorException("Secret variable '" + variableName
                    + "' is not transient: it would be stored in the engine tables and history. Set it with"
                    + " Variables.stringValue(secret, true) (a transient variable)");
        }
        return value.getValue().toString();
    };
}
