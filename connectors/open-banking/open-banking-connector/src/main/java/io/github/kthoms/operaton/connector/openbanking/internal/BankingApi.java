/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.internal;

import java.util.Map;

/**
 * The operations of a banking data provider, one implementation per provider. Each returns its result parameters
 * under the names the README documents; lists are returned as JSON text. Implementations are thread-safe: they cache
 * access tokens in memory, guarded by a lock, and hold nothing else that changes. Not API.
 */
public interface BankingApi {

    /** The provider's name in results: {@code gocardless} or {@code tink}. */
    String name();

    /** Lists the banks of a country. */
    Map<String, Object> institutionsList(Op op);

    /** Creates a consent and returns the link the end user opens. */
    Map<String, Object> consentCreate(Op op);

    /** Reads the state of a consent. */
    Map<String, Object> consentStatus(Op op);

    /** Lists the accounts of a consent. */
    Map<String, Object> accountsList(Op op);

    /** Reads the balances of one account. */
    Map<String, Object> balancesRead(Op op);

    /** Reads the transactions of one account. */
    Map<String, Object> transactionsRead(Op op);

    /** Reports when a consent expires. */
    Map<String, Object> consentExpiry(Op op);

    /** Creates a link that renews a consent. */
    Map<String, Object> consentRenew(Op op);
}
