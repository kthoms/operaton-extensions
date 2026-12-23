/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.internal;

import io.github.kthoms.operaton.connector.openbanking.OpenBankingApiException;
import io.github.kthoms.operaton.connector.openbanking.OpenBankingConfig;
import io.github.kthoms.operaton.connector.openbanking.OpenBankingConsentException;
import io.github.kthoms.operaton.connector.openbanking.OpenBankingConsentException.Kind;
import io.github.kthoms.operaton.connector.openbanking.OpenBankingException;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * GoCardless Bank Account Data (formerly Nordigen), API v2:
 * https://developer.gocardless.com/bank-account-data/ , reference
 * https://bankaccountdata.gocardless.com/api/v2/swagger.json . Authenticates with the user secret
 * ({@code POST /api/v2/token/new/}), keeps the access and the refresh token in memory only and refreshes them
 * before they run out.
 *
 * <p>A consent is a requisition ({@code consentId} is its id) with an end user agreement. Creating one is not
 * idempotent at the provider, so the requisition carries a {@code reference} (the explicit one, or one derived from
 * the job) and a job that runs again looks for a requisition of that reference first. The end user agreement created
 * before the requisition has no reference, so a job that failed between the two leaves that agreement unused (logged
 * with its id) and its retry creates a new one.
 *
 * <p>Thread-safe: the access token is in a {@link TokenCache} (one token call at a time, outside the lock), the
 * refresh token is guarded by a lock; nothing else changes.
 */
public final class GoCardlessApi implements BankingApi {

    private static final Logger LOG = LoggerFactory.getLogger(GoCardlessApi.class);
    private static final int PAGE = 100;
    private static final long SKEW_SECONDS = 60;
    private static final List<String> ACCESS_SCOPE = List.of("balances", "details", "transactions");

    /** The one key of the access token cache: a connection has one token pair. */
    private static final String ACCESS = "access";

    private final OpenBankingConfig config;
    private final URI base;
    private final TokenCache<String> accessTokens = new TokenCache<>(1, SKEW_SECONDS);
    private final Object refreshLock = new Object();
    private String refreshToken;
    private Instant refreshExpiry = Instant.EPOCH;

    public GoCardlessApi(OpenBankingConfig config, URI base) {
        this.config = config;
        this.base = base;
    }

    @Override
    public String name() {
        return "gocardless";
    }

    // ---- institutions

    @Override
    public Map<String, Object> institutionsList(Op op) {
        Params p = op.params();
        p.rejectForProvider(name(), "includeTestProviders");
        String country = p.requiredString("country");
        if (!country.matches("[A-Za-z]{2}")) {
            throw new OpenBankingException(op.id() + ": parameter 'country' must be a two-letter country code");
        }
        Http.Reply reply = get(op, "/api/v2/institutions/?country=" + Http.encode(country.toUpperCase(Locale.ROOT)));
        List<Map<String, Object>> institutions = new ArrayList<>();
        for (Map<String, Object> item : arrayBody(op, reply)) {
            Map<String, Object> out = Results.map();
            out.put("id", Doc.requiredText(op.id(), item, "id"));
            out.put("name", Doc.requiredText(op.id(), item, "name"));
            Results.putIfPresent(out, "bic", Doc.text(op.id(), item, "bic"));
            Results.putIfPresent(out, "transactionTotalDays", Doc.text(op.id(), item, "transaction_total_days"));
            Results.putIfPresent(out, "maxAccessValidForDays", Doc.text(op.id(), item, "max_access_valid_for_days"));
            institutions.add(out);
        }
        Map<String, Object> result = result();
        result.put("institutions", Results.json(institutions));
        result.put("institutionCount", institutions.size());
        return result;
    }

    // ---- consent

    @Override
    public Map<String, Object> consentCreate(Op op) {
        Params p = op.params();
        String institution = p.id("institution");
        String redirect = p.redirect("redirect", op.config().getAllowedRedirectUrls());
        String reference = reference(op);
        int historicalDays = p.integer("maxHistoricalDays", 1, 730, 90);
        int validDays = p.integer("accessValidForDays", 1, 730, 90);
        String language = p.string("userLanguage");
        // user_language: "A two-letter country code (ISO 639-1)", RequisitionRequest in
        // https://bankaccountdata.gocardless.com/api/v2/swagger.json
        if (language != null && !language.matches("[A-Za-z]{2}")) {
            throw new OpenBankingException(op.id() + ": parameter 'userLanguage' must be a two-letter language code");
        }
        boolean accountSelection = p.bool("accountSelection", false);
        Map<String, Object> existing = findRequisition(op, reference, institution, null);
        if (existing != null) {
            return consentLink(op, existing, true);
        }
        String agreement = createAgreement(op, institution, historicalDays, validDays, ACCESS_SCOPE);
        Map<String, Object> created =
                createRequisition(op, institution, redirect, agreement, reference, language, accountSelection);
        return consentLink(op, created, false);
    }

    @Override
    public Map<String, Object> consentStatus(Op op) {
        Map<String, Object> requisition = requisition(op, op.params().id("consentId"));
        Map<String, Object> result = consentFields(op, requisition);
        List<String> accounts = Doc.requiredStrings(op.id(), requisition, "accounts");
        result.put("accountIds", String.join(",", accounts));
        result.put("accountCount", accounts.size());
        return result;
    }

    @Override
    public Map<String, Object> consentExpiry(Op op) {
        Params p = op.params();
        p.rejectForProvider(name(), "credentialsId");
        int renewBeforeDays = p.integer("renewBeforeDays", 0, 365, 7);
        Map<String, Object> requisition = requisition(op, p.id("consentId"));
        String status = status(op, requisition);
        if (!status.equals(Results.LINKED) && !status.equals(Results.EXPIRED)) {
            throw new OpenBankingConsentException(
                    Kind.CONSENT_NOT_GRANTED,
                    op.id() + ": the consent is not granted (requisition status "
                            + Doc.text(op.id(), requisition, "status") + ")");
        }
        String agreementId = Doc.text(op.id(), requisition, "agreement");
        if (agreementId == null) {
            throw new OpenBankingConsentException(Kind.CONSENT_NOT_GRANTED, op.id() + ": the consent has no agreement");
        }
        Map<String, Object> agreement = get(
                        op, "/api/v2/agreements/enduser/" + Http.segment(op.id(), agreementId) + "/")
                .body();
        String accepted = Doc.text(op.id(), agreement, "accepted");
        if (accepted == null) {
            throw new OpenBankingConsentException(
                    Kind.CONSENT_NOT_GRANTED,
                    op.id() + ": the end user has not accepted the consent yet (requisition status "
                            + Doc.text(op.id(), requisition, "status") + ")");
        }
        long validDays = number(op, agreement, "access_valid_for_days");
        Instant expiresAt = Doc.instant(op.id(), "accepted", accepted).plus(validDays, ChronoUnit.DAYS);
        Map<String, Object> result = result();
        result.put("consentId", Doc.requiredText(op.id(), requisition, "id"));
        result.put("status", status);
        Results.expiry(
                result, expiresAt, status.equals(Results.EXPIRED), op.clock().instant(), renewBeforeDays);
        return result;
    }

    @Override
    public Map<String, Object> consentRenew(Op op) {
        Params p = op.params();
        p.rejectForProvider(name(), "credentialsId");
        List<String> allowed = op.config().getAllowedRedirectUrls();
        String redirect = p.optionalRedirect("redirect", allowed);
        Map<String, Object> old = requisition(op, p.id("consentId"));
        String oldId = Doc.requiredText(op.id(), old, "id");
        String institution = Doc.requiredText(op.id(), old, "institution_id");
        if (redirect == null) {
            redirect = Doc.text(op.id(), old, "redirect");
            if (redirect == null) {
                throw new OpenBankingException(
                        op.id() + ": the consent has no redirect to reuse; give the parameter 'redirect'");
            }
            // the provider's answer is checked like a parameter: the allow-list may have changed since
            p.checkRedirect("the redirect of the consent it renews (give the parameter 'redirect')", redirect, allowed);
        }
        String reference = reference(op);
        if (reference.equals(Doc.text(op.id(), old, "reference"))) {
            throw new OpenBankingException(op.id() + ": the reference of the renewal must differ from the reference of "
                    + "the consent it renews");
        }
        Map<String, Object> existing = findRequisition(op, reference, institution, oldId);
        Map<String, Object> renewed = existing;
        boolean replayed = existing != null;
        if (renewed == null) {
            String oldAgreementId = Doc.requiredText(op.id(), old, "agreement");
            Map<String, Object> agreement = get(
                            op, "/api/v2/agreements/enduser/" + Http.segment(op.id(), oldAgreementId) + "/")
                    .body();
            // the renewal grants what the old agreement granted: a missing scope fails, it never widens to the full one
            List<String> scope = Doc.requiredStrings(op.id(), agreement, "access_scope");
            String agreementId = createAgreement(
                    op,
                    institution,
                    (int) number(op, agreement, "max_historical_days"),
                    (int) number(op, agreement, "access_valid_for_days"),
                    scope);
            renewed = createRequisition(
                    op,
                    institution,
                    redirect,
                    agreementId,
                    reference,
                    Doc.text(op.id(), old, "user_language"),
                    Boolean.TRUE.equals(old.get("account_selection")));
        }
        Map<String, Object> result = consentLink(op, renewed, replayed);
        result.put("previousConsentId", oldId);
        return result;
    }

    // ---- accounts, balances, transactions

    @Override
    public Map<String, Object> accountsList(Op op) {
        Params p = op.params();
        boolean details = p.bool("includeDetails", false);
        Map<String, Object> requisition = requisition(op, p.id("consentId"));
        requireLinked(op, requisition);
        List<Map<String, Object>> accounts = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        for (String id : Doc.requiredStrings(op.id(), requisition, "accounts")) {
            String path = "/api/v2/accounts/" + Http.segment(op.id(), id) + "/";
            Map<String, Object> meta = get(op, path).body();
            Map<String, Object> account = Results.map();
            account.put("id", id);
            Results.putIfPresent(account, "iban", Doc.text(op.id(), meta, "iban"));
            Results.putIfPresent(account, "ownerName", Doc.text(op.id(), meta, "owner_name"));
            Results.putIfPresent(account, "status", Doc.text(op.id(), meta, "status"));
            if (details) {
                Map<String, Object> detail =
                        Doc.requiredObject(op.id(), get(op, path + "details/").body(), "account");
                Results.putIfPresent(account, "name", Doc.text(op.id(), detail, "name"));
                Results.putIfPresent(account, "currency", Doc.text(op.id(), detail, "currency"));
                Results.putIfPresent(account, "product", Doc.text(op.id(), detail, "product"));
                Results.putIfPresent(account, "type", Doc.text(op.id(), detail, "cashAccountType"));
            }
            accounts.add(account);
            ids.add(id);
        }
        Map<String, Object> result = result();
        result.put("consentId", Doc.requiredText(op.id(), requisition, "id"));
        result.put("accounts", Results.json(accounts));
        result.put("accountIds", String.join(",", ids));
        result.put("accountCount", accounts.size());
        return result;
    }

    @Override
    public Map<String, Object> balancesRead(Op op) {
        Params p = op.params();
        String consentId = p.id("consentId");
        String requestedAccount = p.id("accountId");
        Map<String, Object> requisition = requisition(op, consentId);
        requireLinked(op, requisition);
        String accountId = member(op, requisition, requestedAccount);
        Map<String, Object> body = get(op, "/api/v2/accounts/" + Http.segment(op.id(), accountId) + "/balances/")
                .body();
        List<Map<String, Object>> balances = new ArrayList<>();
        String booked = null;
        String available = null;
        String bookedCurrency = null;
        for (Map<String, Object> item : Doc.requiredObjects(op.id(), body, "balances")) {
            Map<String, Object> amount = Doc.requiredObject(op.id(), item, "balanceAmount");
            String type = Doc.requiredText(op.id(), item, "balanceType");
            String value = Money.plain(op.id(), amount.get("amount"));
            String currency = Doc.requiredText(op.id(), amount, "currency");
            Map<String, Object> out = Results.map();
            out.put("type", type);
            out.put("amount", value);
            out.put("currency", currency);
            Results.putIfPresent(out, "referenceDate", Doc.text(op.id(), item, "referenceDate"));
            balances.add(out);
            if (booked == null && (type.equals("closingBooked") || type.equals("interimBooked"))) {
                booked = value;
                bookedCurrency = currency;
            }
            if (available == null && type.equals("interimAvailable")) {
                available = value;
            }
        }
        Map<String, Object> result = result();
        result.put("accountId", accountId);
        result.put("balances", Results.json(balances));
        Results.putIfPresent(result, "bookedBalance", booked);
        Results.putIfPresent(result, "availableBalance", available);
        Results.putIfPresent(result, "currency", bookedCurrency);
        return result;
    }

    @Override
    public Map<String, Object> transactionsRead(Op op) {
        Params p = op.params();
        LocalDate from = p.date("dateFrom");
        LocalDate to = p.date("dateTo");
        if (from != null && to != null && from.isAfter(to)) {
            throw new OpenBankingException(op.id() + ": dateFrom must not be after dateTo");
        }
        int limit = p.integer(
                "maxTransactions",
                1,
                op.config().getMaxTransactions(),
                op.config().getMaxTransactions());
        boolean allowTruncation = p.bool("allowTruncation", false);
        String consentId = p.id("consentId");
        String requestedAccount = p.id("accountId");
        Map<String, Object> requisition = requisition(op, consentId);
        requireLinked(op, requisition);
        String accountId = member(op, requisition, requestedAccount);
        StringBuilder path = new StringBuilder("/api/v2/accounts/")
                .append(Http.segment(op.id(), accountId))
                .append("/transactions/");
        String separator = "?";
        if (from != null) {
            path.append(separator).append("date_from=").append(from);
            separator = "&";
        }
        if (to != null) {
            path.append(separator).append("date_to=").append(to);
        }
        Map<String, Object> body =
                Doc.requiredObject(op.id(), get(op, path.toString()).body(), "transactions");
        List<Map<String, Object>> all = new ArrayList<>();
        for (Map<String, Object> item : Doc.requiredObjects(op.id(), body, "booked")) {
            all.add(transaction(op, item, "BOOKED"));
        }
        // optional: BankTransaction lists only 'booked' as required
        // (https://bankaccountdata.gocardless.com/api/v2/swagger.json, components.schemas.BankTransaction)
        List<Map<String, Object>> pending = Doc.optionalObjects(op.id(), body, "pending");
        if (pending != null) {
            for (Map<String, Object> item : pending) {
                all.add(transaction(op, item, "PENDING"));
            }
        }
        List<Map<String, Object>> kept = Results.cap(op.id(), all, limit, allowTruncation);
        Map<String, Object> result = result();
        result.put("accountId", accountId);
        result.put("transactions", Results.json(kept));
        result.put("transactionCount", kept.size());
        result.put("truncated", kept.size() < all.size());
        return result;
    }

    private Map<String, Object> transaction(Op op, Map<String, Object> item, String status) {
        Map<String, Object> amount = Doc.requiredObject(op.id(), item, "transactionAmount");
        String value = Money.plain(op.id(), amount.get("amount"));
        boolean debit = value.startsWith("-");
        Map<String, Object> out = Results.map();
        Results.putIfPresent(out, "id", Doc.text(op.id(), item, "transactionId"));
        out.put("status", status);
        String booking = Doc.text(op.id(), item, "bookingDate");
        Results.putIfPresent(out, "bookingDate", booking);
        Results.putIfPresent(out, "valueDate", Doc.text(op.id(), item, "valueDate"));
        out.put("amount", value);
        out.put("currency", Doc.requiredText(op.id(), amount, "currency"));
        String creditor = Doc.text(op.id(), item, "creditorName");
        String debtor = Doc.text(op.id(), item, "debtorName");
        Results.putIfPresent(
                out,
                "counterpartyName",
                debit ? (creditor != null ? creditor : debtor) : (debtor != null ? debtor : creditor));
        String description = Doc.text(op.id(), item, "remittanceInformationUnstructured");
        if (description == null) {
            // optional: TransactionSchema requires only 'transactionAmount'
            // (https://bankaccountdata.gocardless.com/api/v2/swagger.json, components.schemas.TransactionSchema)
            List<String> lines = Doc.optionalStrings(op.id(), item, "remittanceInformationUnstructuredArray");
            description = lines == null || lines.isEmpty() ? null : String.join(" ", lines);
        }
        Results.putIfPresent(out, "description", description);
        Results.putIfPresent(out, "reference", Doc.text(op.id(), item, "endToEndId"));
        return out;
    }

    // ---- requisitions and agreements

    private Map<String, Object> requisition(Op op, String id) {
        return get(op, "/api/v2/requisitions/" + Http.segment(op.id(), id) + "/")
                .body();
    }

    /** The requisition of an earlier attempt of the same job, or {@code null}. */
    private Map<String, Object> findRequisition(Op op, String reference, String institution, String excludeId) {
        int offset = 0;
        for (int page = 0; page < op.config().getMaxListPages(); page++) {
            Map<String, Object> body = get(op, "/api/v2/requisitions/?limit=" + PAGE + "&offset=" + offset)
                    .body();
            for (Map<String, Object> candidate : Doc.requiredObjects(op.id(), body, "results")) {
                if (reference.equals(Doc.text(op.id(), candidate, "reference"))
                        && institution.equals(Doc.text(op.id(), candidate, "institution_id"))
                        && !Doc.requiredText(op.id(), candidate, "id").equals(excludeId)
                        && !Set.of(Results.EXPIRED, Results.REJECTED, Results.ERROR)
                                .contains(status(op, candidate))) {
                    LOG.info(
                            "{}: found the requisition of an earlier attempt for this reference; creating none",
                            op.id());
                    return candidate;
                }
            }
            if (Doc.text(op.id(), body, "next") == null) {
                return null;
            }
            offset += PAGE;
        }
        throw new OpenBankingException(op.id() + ": more than " + (op.config().getMaxListPages() * PAGE)
                + " requisitions exist, so a requisition of an earlier attempt cannot be ruled out; raise max-list-pages"
                + " (at most 100) or delete old requisitions");
    }

    private String createAgreement(Op op, String institution, int historicalDays, int validDays, List<String> scope) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("institution_id", institution);
        body.put("max_historical_days", historicalDays);
        body.put("access_valid_for_days", validDays);
        body.put("access_scope", scope);
        Map<String, Object> agreement =
                post(op, "/api/v2/agreements/enduser/", body).body();
        return Doc.requiredText(op.id(), agreement, "id");
    }

    private Map<String, Object> createRequisition(
            Op op,
            String institution,
            String redirect,
            String agreement,
            String reference,
            String language,
            boolean accountSelection) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("redirect", redirect);
        body.put("institution_id", institution);
        body.put("agreement", agreement);
        body.put("reference", reference);
        if (language != null) {
            body.put("user_language", language);
        }
        body.put("account_selection", accountSelection);
        try {
            return post(op, "/api/v2/requisitions/", body).body();
        } catch (RuntimeException e) {
            // the agreement exists at the provider. If the requisition was created and only the answer was lost, the
            // retry finds the requisition by its reference and the agreement is in use; otherwise the retry creates a
            // new agreement (an agreement has no reference to be found by) and this one stays unused. It grants
            // nothing until accepted through a requisition; its id names it for a clean-up.
            LOG.warn(
                    "{}: the end user agreement {} was created, but creating the requisition failed; unless the"
                            + " provider created the requisition, a retry creates a new agreement and this one stays"
                            + " unused (delete it with DELETE /api/v2/agreements/enduser/{}/)",
                    op.id(),
                    sanitized(agreement),
                    sanitized(agreement));
            throw e;
        }
    }

    /** The reference of a new requisition: the explicit one, else derived from the job. */
    private String reference(Op op) {
        String reference = op.params().string("reference");
        if (reference == null) {
            reference = op.call().idempotencyKey();
        }
        if (reference == null) {
            throw new OpenBankingException(op.id() + ": no 'reference' given and none can be derived: "
                    + op.call().missingKeyReason());
        }
        if (reference.length() > 256 || !reference.matches("[\\x21-\\x7E]+")) {
            throw new OpenBankingException(
                    op.id() + ": 'reference' must be 1 to 256 printable ASCII characters without whitespace");
        }
        return reference;
    }

    private Map<String, Object> consentFields(Op op, Map<String, Object> requisition) {
        Map<String, Object> result = result();
        result.put("consentId", Doc.requiredText(op.id(), requisition, "id"));
        result.put("status", status(op, requisition));
        result.put("providerStatus", Doc.requiredText(op.id(), requisition, "status"));
        Results.putIfPresent(result, "reference", Doc.text(op.id(), requisition, "reference"));
        Results.putIfPresent(result, "institution", Doc.text(op.id(), requisition, "institution_id"));
        return result;
    }

    /** The result of creating (or finding) a consent: its fields and the link the end user opens. */
    private Map<String, Object> consentLink(Op op, Map<String, Object> requisition, boolean replayed) {
        Map<String, Object> result = consentFields(op, requisition);
        result.put("link", Doc.requiredText(op.id(), requisition, "link"));
        result.put("idempotentReplayed", replayed);
        return result;
    }

    /**
     * The normalized state of a requisition. The codes are the ones of the API's {@code StatusEnum}; one it does not
     * list fails, so that a change of the API shows instead of being mapped to a guess.
     */
    private static String status(Op op, Map<String, Object> requisition) {
        String code = Doc.requiredText(op.id(), requisition, "status");
        return switch (code) {
            case "CR", "ID", "GC", "UA", "SA", "GA" -> Results.PENDING;
            case "LN" -> Results.LINKED;
            case "RJ" -> Results.REJECTED;
            case "EX" -> Results.EXPIRED;
            case "ER", "SU" -> Results.ERROR;
            default ->
                throw new OpenBankingException(op.id() + ": the provider reported the requisition status '"
                        + sanitized(code) + "', which this version does not know");
        };
    }

    private static String sanitized(String value) {
        String identifier = Codes.identifier(value);
        return identifier == null ? "(not an identifier)" : identifier;
    }

    private void requireLinked(Op op, Map<String, Object> requisition) {
        String status = status(op, requisition);
        if (status.equals(Results.LINKED)) {
            return;
        }
        if (status.equals(Results.EXPIRED)) {
            throw new OpenBankingConsentException(
                    Kind.CONSENT_EXPIRED, op.id() + ": the consent has expired; renew it");
        }
        throw new OpenBankingConsentException(
                Kind.CONSENT_NOT_GRANTED,
                op.id() + ": the consent is not granted (requisition status " + Doc.text(op.id(), requisition, "status")
                        + ")");
    }

    /** The account id when it belongs to the consent: another applicant's account is never read through it. */
    private String member(Op op, Map<String, Object> requisition, String accountId) {
        if (!Doc.requiredStrings(op.id(), requisition, "accounts").contains(accountId)) {
            throw new OpenBankingException(
                    op.id() + ": the account '" + accountId + "' does not belong to the consent");
        }
        return accountId;
    }

    private static long number(Op op, Map<String, Object> from, String key) {
        String text = Doc.requiredText(op.id(), from, key);
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException e) {
            throw new OpenBankingException(op.id() + ": the provider reported '" + key + "' that is no whole number");
        }
    }

    private Map<String, Object> result() {
        Map<String, Object> result = Results.map();
        result.put("provider", name());
        return result;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> arrayBody(Op op, Http.Reply reply) {
        Object items = reply.body().get(Http.ARRAY_BODY);
        if (!(items instanceof List<?> list)) {
            throw new OpenBankingException(op.id() + ": the answer of the provider is no list of institutions");
        }
        return (List<Map<String, Object>>) list;
    }

    // ---- HTTP with the token

    private Http.Reply get(Op op, String path) {
        return send(op, "GET", path, null, true);
    }

    private Http.Reply post(Op op, String path, Map<String, Object> body) {
        return send(op, "POST", path, Json.write(body), false);
    }

    private Http.Reply send(Op op, String method, String path, String body, boolean idempotent) {
        for (int attempt = 0; ; attempt++) {
            String token = token(op);
            try {
                return op.http()
                        .send(
                                op.id(),
                                new Http.Request(
                                        method,
                                        URI.create(base + path),
                                        Map.of("Authorization", "Bearer " + token),
                                        body,
                                        "application/json",
                                        idempotent,
                                        Set.of()),
                                op.deadline());
            } catch (OpenBankingApiException e) {
                if (e.httpStatus() != 401 || attempt > 0) {
                    throw e;
                }
                LOG.info("{}: the provider rejected the access token; requesting a new one once", op.id());
                forget(token);
            }
        }
    }

    private void forget(String token) {
        accessTokens.forget(ACCESS, token);
    }

    /**
     * The access token: cached, else refreshed with the refresh token, else newly obtained with the user secret. One
     * token call at a time per connection, outside any lock that a thread with a valid token would wait for.
     */
    private String token(Op op) {
        return accessTokens.get(op, ACCESS, () -> fetchToken(op));
    }

    private TokenCache.Token fetchToken(Op op) {
        Instant now = op.clock().instant();
        String refresh;
        synchronized (refreshLock) {
            refresh = refreshToken != null
                            && refreshExpiry.minusSeconds(SKEW_SECONDS).isAfter(now)
                    ? refreshToken
                    : null;
        }
        if (refresh != null) {
            try {
                Map<String, Object> body = tokenCall(op, "/api/v2/token/refresh/", Map.of("refresh", refresh));
                return new TokenCache.Token(
                        Doc.requiredText(op.id(), body, "access"), now.plusSeconds(number(op, body, "access_expires")));
            } catch (OpenBankingApiException e) {
                if (e.httpStatus() != 401 && e.httpStatus() != 400) {
                    throw e;
                }
                LOG.warn("{}: the provider rejected the refresh token; requesting a new token pair", op.id());
                synchronized (refreshLock) {
                    if (refresh.equals(refreshToken)) {
                        refreshToken = null;
                    }
                }
            }
        }
        Map<String, Object> credentials = new LinkedHashMap<>();
        credentials.put("secret_id", config.getSecretId());
        credentials.put("secret_key", config.getSecretKey());
        Map<String, Object> body = tokenCall(op, "/api/v2/token/new/", credentials);
        TokenCache.Token access = new TokenCache.Token(
                Doc.requiredText(op.id(), body, "access"), now.plusSeconds(number(op, body, "access_expires")));
        String newRefresh = Doc.requiredText(op.id(), body, "refresh");
        Instant newRefreshExpiry = now.plusSeconds(number(op, body, "refresh_expires"));
        synchronized (refreshLock) {
            refreshToken = newRefresh;
            refreshExpiry = newRefreshExpiry;
        }
        return access;
    }

    private Map<String, Object> tokenCall(Op op, String path, Map<String, Object> body) {
        return op.http()
                .send(
                        op.id(),
                        new Http.Request(
                                "POST",
                                URI.create(base + path),
                                Map.of(),
                                Json.write(body),
                                "application/json",
                                true,
                                Set.of()),
                        op.deadline())
                .body();
    }
}
