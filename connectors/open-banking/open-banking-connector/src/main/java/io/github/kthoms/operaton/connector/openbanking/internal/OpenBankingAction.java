/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.internal;

import io.github.kthoms.operaton.connector.openbanking.OpenBankingClient;
import io.github.kthoms.operaton.connector.openbanking.OpenBankingConsentException;
import io.github.kthoms.operaton.connector.openbanking.OpenBankingException;
import io.github.kthoms.operaton.connector.openbanking.OpenBankingRegistry;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * One operation: its connector id, its parameters and the provider method that runs it. Connectors and delegates
 * only differ in where they take the parameters from and where they put the results. Not API.
 */
public enum OpenBankingAction {
    INSTITUTIONS_LIST(
            "open-banking-institutions-list", BankingApi::institutionsList, "country", "includeTestProviders"),
    CONSENT_CREATE(
            "open-banking-consent-create",
            BankingApi::consentCreate,
            "institution",
            "redirect",
            "reference",
            "userLanguage",
            "maxHistoricalDays",
            "accessValidForDays",
            "accountSelection"),
    CONSENT_STATUS("open-banking-consent-status", BankingApi::consentStatus, "consentId"),
    ACCOUNTS_LIST("open-banking-accounts-list", BankingApi::accountsList, "consentId", "includeDetails"),
    BALANCES_READ("open-banking-balances-read", BankingApi::balancesRead, "consentId", "accountId"),
    TRANSACTIONS_READ(
            "open-banking-transactions-read",
            BankingApi::transactionsRead,
            "consentId",
            "accountId",
            "dateFrom",
            "dateTo",
            "maxTransactions",
            "allowTruncation"),
    CONSENT_EXPIRY(
            "open-banking-consent-expiry", BankingApi::consentExpiry, "consentId", "renewBeforeDays", "credentialsId"),
    CONSENT_RENEW(
            "open-banking-consent-renew",
            BankingApi::consentRenew,
            "consentId",
            "redirect",
            "reference",
            "credentialsId");

    private final String id;
    private final BiFunction<BankingApi, Op, Map<String, Object>> run;
    private final Set<String> parameters = new HashSet<>();

    OpenBankingAction(String id, BiFunction<BankingApi, Op, Map<String, Object>> run, String... parameters) {
        this.id = id;
        this.run = run;
        this.parameters.add("connection");
        this.parameters.add("bpmnErrorOn");
        this.parameters.addAll(List.of(parameters));
    }

    /** The connector id. */
    public String id() {
        return id;
    }

    /**
     * Runs the action.
     *
     * @param parameters the parameters of the call
     * @param extraAllowed further parameter names that the caller consumes itself (the delegates' result prefix)
     * @param call where in a process the call runs
     * @return the result parameters
     * @throws BpmnError when the consent fails in a way that {@code bpmnErrorOn} selects
     * @throws OpenBankingException for every other failure
     */
    public Map<String, Object> execute(
            OpenBankingRegistry registry, Map<String, Object> parameters, Set<String> extraAllowed, CallContext call) {
        Params params = new Params(id, parameters);
        Set<String> allowed = new HashSet<>(this.parameters);
        allowed.addAll(extraAllowed);
        params.rejectUnknown(allowed);
        Set<OpenBankingConsentException.Kind> bpmnErrorOn = bpmnErrorOn(params);
        OpenBankingClient client = registry.connection(params.string("connection"));
        Op op = new Op(
                id,
                params,
                client.config(),
                client.http(),
                Deadline.after(client.config().getMaxOperationDuration()),
                call,
                client.clock());
        try {
            return run.apply(client.api(), op);
        } catch (OpenBankingConsentException e) {
            if (bpmnErrorOn.contains(e.kind())) {
                throw new BpmnError(e.kind().bpmnErrorCode(), e.getMessage(), e);
            }
            throw e;
        }
    }

    private Set<OpenBankingConsentException.Kind> bpmnErrorOn(Params params) {
        Set<OpenBankingConsentException.Kind> kinds = EnumSet.noneOf(OpenBankingConsentException.Kind.class);
        String value = params.string("bpmnErrorOn");
        if (value == null) {
            return kinds;
        }
        for (String part : value.split("[,;]")) {
            String name = part.trim();
            if (name.isEmpty()) {
                continue;
            }
            try {
                kinds.add(OpenBankingConsentException.Kind.valueOf(name));
            } catch (IllegalArgumentException e) {
                throw new OpenBankingException(id + ": parameter 'bpmnErrorOn' has an unknown value; allowed: "
                        + List.of(OpenBankingConsentException.Kind.values()));
            }
        }
        return kinds;
    }
}
