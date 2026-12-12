/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.jdbc.delegate;

import io.github.kthoms.operaton.connector.jdbc.ColumnCase;
import io.github.kthoms.operaton.connector.jdbc.JdbcOperations;
import io.github.kthoms.operaton.connector.jdbc.JdbcParameters;
import io.github.kthoms.operaton.connector.jdbc.internal.LongText;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.Expression;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Java delegate alternative to the {@code jdbc-update} connector. Fields: {@code sql} (literal), {@code datasource},
 * {@code parameters}, {@code parameterTypes}, {@code timeout}, {@code columnCase}, {@code returnGeneratedKeys},
 * {@code generatedKeyColumns}, and the optional result variable names {@code updateCountVariable},
 * {@code generatedKeyVariable} and {@code generatedKeysVariable}. A generated-key variable implies
 * {@code returnGeneratedKeys}.
 *
 * <p>A text generated key longer than the {@code string-variable-limit} of the plugin (default 2000: a string
 * variable is stored in at most 2000 characters on Oracle and 4000 on the other databases) is stored as a JSON object
 * value that reads back as the same {@code String}; that needs Spin JSON in the engine. A generated key is assumed to
 * have at most {@value #LONGEST_GENERATED_KEY} characters: with a smaller limit and no JSON serializer in the engine
 * the delegate refuses before the statement runs, because a failure to store the key after the statement committed
 * would make every job retry run it again.
 */
public class JdbcUpdateDelegate extends AbstractJdbcDelegate {

    /** The assumed longest text generated key: a UUID, a ULID or a ROWID are far below it. */
    static final int LONGEST_GENERATED_KEY = 255;

    protected Expression returnGeneratedKeys;
    protected Expression generatedKeyColumns;
    protected Expression updateCountVariable;
    protected Expression generatedKeyVariable;
    protected Expression generatedKeysVariable;

    @Override
    public void execute(DelegateExecution execution) {
        String sqlText = literalSql();
        Object cc = eval(columnCase, execution);
        boolean keys =
                JdbcParameters.bool(JdbcParameters.RETURN_GENERATED_KEYS, eval(returnGeneratedKeys, execution), false)
                        || generatedKeyVariable != null
                        || generatedKeysVariable != null;
        var update = new JdbcOperations.Update(
                JdbcQueryDelegate.text(eval(datasource, execution)),
                sqlText,
                sqlParameters(sqlText, execution),
                JdbcParameters.types(eval(parameterTypes, execution)),
                JdbcParameters.integer(JdbcParameters.TIMEOUT, eval(timeout, execution)),
                keys,
                JdbcParameters.stringList(JdbcParameters.GENERATED_KEY_COLUMNS, eval(generatedKeyColumns, execution)),
                cc == null ? ColumnCase.AS_IS : ColumnCase.parse(cc));
        JdbcOperations operations = operations();
        int limit = operations.stringVariableLimit();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        if (generatedKeyVariable != null && limit < LONGEST_GENERATED_KEY) {
            LongText.requireStorable(
                    configuration,
                    "jdbc-update",
                    "the generated key may be a text of up to " + LONGEST_GENERATED_KEY
                            + " characters and the string-variable-limit is only " + limit,
                    LONGEST_GENERATED_KEY);
        }
        JdbcOperations.UpdateResult result = operations.update(update);
        if (updateCountVariable != null) {
            execution.setVariable(JdbcQueryDelegate.text(eval(updateCountVariable, execution)), result.updateCount());
        }
        if (generatedKeyVariable != null) {
            execution.setVariable(
                    JdbcQueryDelegate.text(eval(generatedKeyVariable, execution)),
                    LongText.value(
                            result.generatedKeys().isEmpty()
                                    ? null
                                    : result.generatedKeys()
                                            .get(0)
                                            .values()
                                            .iterator()
                                            .next(),
                            limit,
                            configuration));
        }
        if (generatedKeysVariable != null) {
            execution.setVariable(
                    JdbcQueryDelegate.text(eval(generatedKeysVariable, execution)), result.generatedKeys());
        }
    }
}
