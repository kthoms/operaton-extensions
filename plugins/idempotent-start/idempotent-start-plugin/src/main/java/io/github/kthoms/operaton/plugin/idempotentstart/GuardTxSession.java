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
package io.github.kthoms.operaton.plugin.idempotentstart;

import org.apache.ibatis.session.SqlSession;
import org.operaton.bpm.engine.impl.cfg.TransactionContext;
import org.operaton.bpm.engine.impl.cfg.TransactionState;
import org.operaton.bpm.engine.impl.cfg.standalone.StandaloneTransactionContext;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.interceptor.Session;
import org.operaton.bpm.engine.impl.interceptor.SessionFactory;

/**
 * A per-command session of the plugin: it makes sure the MyBatis session of a standalone engine commits and
 * rolls back the plugin's plain JDBC writes with the command, registered once per command however many guarded
 * starts and ends the command has. The engine opens one instance per command context ({@code
 * CommandContext.getSession}) and closes it with the context. The same construction as the correlation inbox
 * plugin of this repository.
 *
 * <p>Why it is needed: a plain JDBC write does not mark the MyBatis session as changed, so {@code
 * DbSqlSession.rollback()} of a failing command does nothing and closing the connection (which switches auto
 * commit back on) commits the guard row of a start that failed after its start listener ran. The rollback hook
 * rolls the session back explicitly; the commit hook commits it in the COMMITTING phase.
 *
 * <p>Under Spring or JTA the transaction manager owns the connection and commits or rolls back everything
 * written on it, so nothing is registered.
 */
final class GuardTxSession implements Session {

    private boolean registered;

    /** Registers the commit and rollback hooks of this command, once; nothing when the engine does not use MyBatis transactions. */
    void register(CommandContext commandContext, SqlSession session) {
        if (registered) {
            return;
        }
        TransactionContext transaction = commandContext.getTransactionContext();
        if (transaction instanceof StandaloneTransactionContext) {
            transaction.addTransactionListener(TransactionState.COMMITTING, context -> session.commit(true));
            transaction.addTransactionListener(TransactionState.ROLLINGBACK, context -> session.rollback(true));
        }
        registered = true;
    }

    /** Opens the session of a command context. */
    static final class Factory implements SessionFactory {

        @Override
        public Class<?> getSessionType() {
            return GuardTxSession.class;
        }

        @Override
        public Session openSession() {
            return new GuardTxSession();
        }
    }
}
