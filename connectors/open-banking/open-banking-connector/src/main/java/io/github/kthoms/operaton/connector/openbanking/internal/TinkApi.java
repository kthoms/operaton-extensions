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
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Tink (https://docs.tink.com/): client credentials token, a Tink user per applicant (the {@code consentId} is its
 * external user id), Tink Link for the consent, and the data API v2 ({@code /data/v2/...}) read with a user access
 * token. Client and user tokens are cached in memory only.
 *
 * <p>Every call is idempotent at Tink (a user is identified by its external id, an authorization code is only a
 * code), so a job that runs again repeats them harmlessly.
 *
 * <p>A {@code 401} drops the token the call used and repeats the call once with a new one (a revoked or rotated
 * token would otherwise stay cached until it runs out).
 *
 * <p>Thread-safe: the tokens are in {@link TokenCache}s (one token call per key at a time, outside the lock), nothing
 * else changes.
 */
public final class TinkApi implements BankingApi {

    /** The link host of Tink Link: fixed, and only ever put into a link for the end user, never called. */
    static final String LINK_HOST = "https://link.tink.com";

    /** The client id of Tink Link, a constant of the delegated authorization (https://docs.tink.com/). */
    private static final String ACTOR_CLIENT_ID = "df05e4b379934cd09963197cc855bfe9";

    private static final String LINK_SCOPE = "authorization:read,authorization:grant,credentials:refresh,"
            + "credentials:read,credentials:write,providers:read,user:read";
    private static final String DATA_SCOPE = "accounts:read,balances:read,transactions:read,provider-consents:read";
    private static final Pattern EXTERNAL_USER = Pattern.compile("[a-z0-9-]{1,64}");
    private static final long SKEW_SECONDS = 60;
    private static final int PAGE = 100;
    private static final int MAX_PAGES = 100;
    private static final int MAX_CACHED_USERS = 256;

    private static final Logger LOG = LoggerFactory.getLogger(TinkApi.class);

    /** Who a call authenticates as: the client with a scope, or a user (external user id). */
    private record Auth(String clientScope, String user) {
        static Auth client(String scope) {
            return new Auth(scope, null);
        }

        static Auth user(String externalUserId) {
            return new Auth(null, externalUserId);
        }
    }

    private final OpenBankingConfig config;
    private final URI base;
    private final TokenCache<String> clientTokens = new TokenCache<>(16, SKEW_SECONDS);
    private final TokenCache<String> userTokens = new TokenCache<>(MAX_CACHED_USERS, SKEW_SECONDS);

    public TinkApi(OpenBankingConfig config, URI base) {
        this.config = config;
        this.base = base;
    }

    @Override
    public String name() {
        return "tink";
    }

    // ---- institutions

    @Override
    public Map<String, Object> institutionsList(Op op) {
        Params p = op.params();
        String country = p.requiredString("country");
        if (!country.matches("[A-Za-z]{2}")) {
            throw new OpenBankingException(op.id() + ": parameter 'country' must be a two-letter country code");
        }
        boolean test = p.bool("includeTestProviders", false);
        Map<String, Object> body = get(
                        op,
                        Auth.client("providers:read"),
                        "/api/v1/providers/" + Http.segment(op.id(), country.toUpperCase(Locale.ROOT))
                                + "?includeTestProviders=" + test)
                .body();
        List<Map<String, Object>> institutions = new ArrayList<>();
        for (Map<String, Object> item : Doc.requiredObjects(op.id(), body, "providers")) {
            Map<String, Object> out = Results.map();
            out.put("id", Doc.requiredText(op.id(), item, "name"));
            out.put("name", Doc.requiredText(op.id(), item, "displayName"));
            Results.putIfPresent(out, "financialInstitutionId", Doc.text(op.id(), item, "financialInstitutionId"));
            Results.putIfPresent(out, "type", Doc.text(op.id(), item, "type"));
            Results.putIfPresent(out, "status", Doc.text(op.id(), item, "status"));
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
        p.rejectForProvider(name(), "maxHistoricalDays", "accessValidForDays", "accountSelection", "userLanguage");
        String redirect = p.redirect("redirect", config.getAllowedRedirectUrls());
        String given = p.string("reference");
        String reference = given != null ? externalUser(op, given, "reference") : derivedExternalUser(op);
        String institution = p.optionalId("institution");
        Auth client = Auth.client("user:create,authorization:grant");
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("external_user_id", reference);
        user.put("market", config.getMarket());
        user.put("locale", config.getLocale());
        String userJson = Json.write(user);
        // 409: the user of this reference exists already, which is the repeat of an earlier attempt
        Http.Reply created = authorized(
                op,
                client,
                token -> new Http.Request(
                        "POST",
                        URI.create(base + "/api/v1/user/create"),
                        bearer(token),
                        userJson,
                        "application/json",
                        true,
                        Set.of(409)));
        boolean replayed = created.status() == 409;
        String code = delegatedCode(op, client, reference);
        List<Map.Entry<String, String>> query = new ArrayList<>();
        query.add(entry("client_id", config.getClientId()));
        query.add(entry("redirect_uri", redirect));
        query.add(entry("authorization_code", code));
        query.add(entry("market", config.getMarket()));
        query.add(entry("locale", config.getLocale()));
        query.add(entry("state", reference));
        if (institution != null) {
            query.add(entry("input_provider", institution));
        }
        Map<String, Object> result = result();
        result.put("consentId", reference);
        result.put("status", Results.PENDING);
        result.put("link", LINK_HOST + "/1.0/transactions/connect-accounts?" + Http.form(query));
        result.put("reference", reference);
        Results.putIfPresent(result, "institution", institution);
        result.put("idempotentReplayed", replayed);
        return result;
    }

    @Override
    public Map<String, Object> consentStatus(Op op) {
        String consentId = externalUser(op, op.params().requiredString("consentId"), "consentId");
        List<Map<String, Object>> consents = consents(op, consentId);
        Map<String, Object> result = result();
        result.put("consentId", consentId);
        String aggregate = Results.PENDING;
        String providerStatus = null;
        List<String> accounts = new ArrayList<>();
        List<Map<String, Object>> shown = new ArrayList<>();
        for (Map<String, Object> consent : consents) {
            String status = (String) consent.get("status");
            if (rank(status) > rank(aggregate) || providerStatus == null) {
                aggregate = status;
                providerStatus = (String) consent.get("providerStatus");
            }
            for (String id : Doc.requiredStrings(op.id(), consent, "accountIds")) {
                if (!accounts.contains(id)) {
                    accounts.add(id);
                }
            }
            Map<String, Object> view = new LinkedHashMap<>(consent);
            view.put("accountIds", String.join(",", Doc.requiredStrings(op.id(), consent, "accountIds")));
            shown.add(view);
        }
        result.put("status", aggregate);
        result.put("providerStatus", providerStatus == null ? "NO_CONSENT" : providerStatus);
        result.put("accountIds", String.join(",", accounts));
        result.put("accountCount", accounts.size());
        result.put("consents", Results.json(shown));
        return result;
    }

    @Override
    public Map<String, Object> consentExpiry(Op op) {
        Params p = op.params();
        int renewBeforeDays = p.integer("renewBeforeDays", 0, 365, 7);
        String consentId = externalUser(op, p.requiredString("consentId"), "consentId");
        Map<String, Object> consent = pickConsent(op, consents(op, consentId), p.optionalId("credentialsId"));
        Instant expiresAt = Instant.parse((String) consent.get("expiresAt"));
        Map<String, Object> result = result();
        result.put("consentId", consentId);
        result.put("status", consent.get("status"));
        result.put("credentialsId", consent.get("credentialsId"));
        Results.expiry(
                result,
                expiresAt,
                Results.EXPIRED.equals(consent.get("status")),
                op.clock().instant(),
                renewBeforeDays);
        return result;
    }

    @Override
    public Map<String, Object> consentRenew(Op op) {
        Params p = op.params();
        p.rejectForProvider(name(), "reference");
        String consentId = externalUser(op, p.requiredString("consentId"), "consentId");
        String redirect = p.redirect("redirect", config.getAllowedRedirectUrls());
        Map<String, Object> consent = pickConsent(op, consents(op, consentId), p.optionalId("credentialsId"));
        String credentialsId = (String) consent.get("credentialsId");
        String code = delegatedCode(op, Auth.client("authorization:grant"), consentId);
        List<Map.Entry<String, String>> query = new ArrayList<>();
        query.add(entry("client_id", config.getClientId()));
        query.add(entry("redirect_uri", redirect));
        query.add(entry("credentials_id", credentialsId));
        query.add(entry("authorization_code", code));
        query.add(entry("market", config.getMarket()));
        query.add(entry("state", consentId));
        Map<String, Object> result = result();
        result.put("consentId", consentId);
        result.put("previousConsentId", consentId);
        result.put("status", Results.PENDING);
        result.put("credentialsId", credentialsId);
        result.put("link", LINK_HOST + "/1.0/transactions/update-consent?" + Http.form(query));
        result.put("reference", consentId);
        result.put("idempotentReplayed", false);
        return result;
    }

    // ---- accounts, balances, transactions

    @Override
    public Map<String, Object> accountsList(Op op) {
        Params p = op.params();
        p.rejectForProvider(name(), "includeDetails");
        String consentId = externalUser(op, p.requiredString("consentId"), "consentId");
        requireLinkedConsent(op, consents(op, consentId), null);
        Auth token = Auth.user(consentId);
        List<Map<String, Object>> accounts = new ArrayList<>();
        String pageToken = null;
        for (int page = 0; page < MAX_PAGES; page++) {
            Map<String, Object> body = get(
                            op,
                            token,
                            "/data/v2/accounts" + (pageToken == null ? "" : "?pageToken=" + Http.encode(pageToken)))
                    .body();
            for (Map<String, Object> item : Doc.requiredObjects(op.id(), body, "accounts")) {
                accounts.add(account(op, item));
            }
            pageToken = Doc.text(op.id(), body, "nextPageToken");
            if (pageToken == null) {
                break;
            }
        }
        if (pageToken != null) {
            throw new OpenBankingException(op.id() + ": more than " + MAX_PAGES + " pages of accounts");
        }
        Map<String, Object> result = result();
        result.put("consentId", consentId);
        result.put("accounts", Results.json(accounts));
        result.put(
                "accountIds",
                String.join(
                        ",", accounts.stream().map(a -> (String) a.get("id")).toList()));
        result.put("accountCount", accounts.size());
        return result;
    }

    private Map<String, Object> account(Op op, Map<String, Object> item) {
        Map<String, Object> out = Results.map();
        out.put("id", Doc.requiredText(op.id(), item, "id"));
        Results.putIfPresent(out, "name", Doc.text(op.id(), item, "name"));
        Results.putIfPresent(out, "type", Doc.text(op.id(), item, "type"));
        Map<String, Object> identifiers = Doc.object(op.id(), item, "identifiers");
        if (identifiers != null) {
            Map<String, Object> iban = Doc.object(op.id(), identifiers, "iban");
            if (iban != null) {
                Results.putIfPresent(out, "iban", Doc.text(op.id(), iban, "iban"));
            }
        }
        Map<String, Object> balances = Doc.object(op.id(), item, "balances");
        Map<String, Object> booked = balances == null ? null : Doc.object(op.id(), balances, "booked");
        Map<String, Object> amount = booked == null ? null : Doc.object(op.id(), booked, "amount");
        if (amount != null) {
            Results.putIfPresent(out, "currency", Doc.text(op.id(), amount, "currencyCode"));
        }
        Results.putIfPresent(out, "financialInstitutionId", Doc.text(op.id(), item, "financialInstitutionId"));
        return out;
    }

    @Override
    public Map<String, Object> balancesRead(Op op) {
        Params p = op.params();
        String consentId = externalUser(op, p.requiredString("consentId"), "consentId");
        String accountId = p.id("accountId");
        requireLinkedConsent(op, consents(op, consentId), accountId);
        Map<String, Object> body = get(
                        op, Auth.user(consentId), "/data/v2/accounts/" + Http.segment(op.id(), accountId) + "/balances")
                .body();
        Map<String, Object> balances = Doc.requiredObject(op.id(), body, "balances");
        List<Map<String, Object>> list = new ArrayList<>();
        String booked = null;
        String available = null;
        String currency = null;
        for (Map.Entry<String, Object> entry : balances.entrySet()) {
            if (!(entry.getValue() instanceof Map)) {
                throw new OpenBankingException(
                        op.id() + ": the answer of the provider has a balance that is no object");
            }
            Map<String, Object> amount = money(op, Doc.requiredObject(op.id(), balances, entry.getKey()));
            Map<String, Object> out = Results.map();
            out.put("type", entry.getKey());
            out.put("amount", amount.get("amount"));
            out.put("currency", amount.get("currency"));
            list.add(out);
            if (entry.getKey().equals("bookedBalance")) {
                booked = (String) amount.get("amount");
                currency = (String) amount.get("currency");
            }
            if (entry.getKey().equals("availableBalanceExcludingCredit")) {
                available = (String) amount.get("amount");
            }
        }
        Map<String, Object> result = result();
        result.put("accountId", accountId);
        result.put("balances", Results.json(list));
        Results.putIfPresent(result, "bookedBalance", booked);
        Results.putIfPresent(result, "availableBalance", available);
        Results.putIfPresent(result, "currency", currency);
        return result;
    }

    @Override
    public Map<String, Object> transactionsRead(Op op) {
        Params p = op.params();
        var from = p.date("dateFrom");
        var to = p.date("dateTo");
        if (from != null && to != null && from.isAfter(to)) {
            throw new OpenBankingException(op.id() + ": dateFrom must not be after dateTo");
        }
        int limit = p.integer(
                "maxTransactions",
                1,
                op.config().getMaxTransactions(),
                op.config().getMaxTransactions());
        boolean allowTruncation = p.bool("allowTruncation", false);
        String consentId = externalUser(op, p.requiredString("consentId"), "consentId");
        String accountId = p.id("accountId");
        requireLinkedConsent(op, consents(op, consentId), accountId);
        Auth token = Auth.user(consentId);
        List<Map<String, Object>> all = new ArrayList<>();
        String pageToken = null;
        for (int page = 0; page < MAX_PAGES && all.size() <= limit; page++) {
            StringBuilder path = new StringBuilder("/data/v2/transactions?accountIdIn=")
                    .append(Http.encode(accountId))
                    .append("&pageSize=")
                    .append(PAGE);
            if (from != null) {
                path.append("&bookedDateGte=").append(from);
            }
            if (to != null) {
                path.append("&bookedDateLte=").append(to);
            }
            if (pageToken != null) {
                path.append("&pageToken=").append(Http.encode(pageToken));
            }
            Map<String, Object> body = get(op, token, path.toString()).body();
            for (Map<String, Object> item : Doc.requiredObjects(op.id(), body, "transactions")) {
                all.add(transaction(op, item));
            }
            pageToken = Doc.text(op.id(), body, "nextPageToken");
            if (pageToken == null) {
                break;
            }
        }
        // the page limit was reached with a next page pending and the cap not exceeded: the list is incomplete
        boolean pagesLeft = pageToken != null && all.size() <= limit;
        if (pagesLeft && !allowTruncation) {
            throw new OpenBankingException(op.id() + ": the provider has more than " + MAX_PAGES + " pages of"
                    + " transactions; narrow dateFrom/dateTo or set allowTruncation=true to accept the first "
                    + all.size());
        }
        List<Map<String, Object>> kept = Results.cap(op.id(), all, limit, allowTruncation);
        Map<String, Object> result = result();
        result.put("accountId", accountId);
        result.put("transactions", Results.json(kept));
        result.put("transactionCount", kept.size());
        result.put("truncated", pagesLeft || kept.size() < all.size());
        return result;
    }

    private Map<String, Object> transaction(Op op, Map<String, Object> item) {
        Map<String, Object> amount = money(op, Doc.requiredObject(op.id(), item, "amount"));
        Map<String, Object> out = Results.map();
        Results.putIfPresent(out, "id", Doc.text(op.id(), item, "id"));
        Results.putIfPresent(out, "status", Doc.text(op.id(), item, "status"));
        Map<String, Object> dates = Doc.object(op.id(), item, "dates");
        if (dates != null) {
            Results.putIfPresent(out, "bookingDate", Doc.text(op.id(), dates, "booked"));
            Results.putIfPresent(out, "valueDate", Doc.text(op.id(), dates, "value"));
        }
        out.put("amount", amount.get("amount"));
        out.put("currency", amount.get("currency"));
        Map<String, Object> merchant = Doc.object(op.id(), item, "merchantInformation");
        Map<String, Object> descriptions = Doc.object(op.id(), item, "descriptions");
        String counterparty = merchant == null ? null : Doc.text(op.id(), merchant, "merchantName");
        if (counterparty == null && descriptions != null) {
            counterparty = Doc.text(op.id(), descriptions, "display");
        }
        Results.putIfPresent(out, "counterpartyName", counterparty);
        if (descriptions != null) {
            Results.putIfPresent(out, "description", Doc.text(op.id(), descriptions, "original"));
        }
        Results.putIfPresent(out, "reference", Doc.text(op.id(), item, "reference"));
        return out;
    }

    /** {@code {amount: {currencyCode, value: {unscaledValue, scale}}}} (or the amount object itself) as amount and currency. */
    private Map<String, Object> money(Op op, Map<String, Object> holder) {
        Map<String, Object> amount =
                holder.containsKey("amount") ? Doc.requiredObject(op.id(), holder, "amount") : holder;
        Map<String, Object> value = Doc.requiredObject(op.id(), amount, "value");
        Map<String, Object> out = Results.map();
        out.put("amount", Money.exact(op.id(), value.get("unscaledValue"), value.get("scale")));
        out.put("currency", Doc.requiredText(op.id(), amount, "currencyCode"));
        return out;
    }

    // ---- consents (provider-consents)

    /**
     * The consents of a user, normalized: {@code credentialsId}, {@code providerName}, {@code providerStatus},
     * {@code status}, {@code accountIds} (a list) and, when the provider reports one, {@code expiresAt}.
     */
    private List<Map<String, Object>> consents(Op op, String externalUserId) {
        Map<String, Object> body =
                get(op, Auth.user(externalUserId), "/api/v1/provider-consents").body();
        List<Map<String, Object>> consents = new ArrayList<>();
        for (Map<String, Object> item : Doc.requiredObjects(op.id(), body, "providerConsents")) {
            Map<String, Object> out = Results.map();
            out.put("credentialsId", Doc.requiredText(op.id(), item, "credentialsId"));
            Results.putIfPresent(out, "providerName", Doc.text(op.id(), item, "providerName"));
            String providerStatus = Doc.requiredText(op.id(), item, "status");
            out.put("providerStatus", providerStatus);
            out.put("status", status(op, providerStatus));
            out.put("accountIds", Doc.requiredStrings(op.id(), item, "accountIds"));
            String expiry = Doc.text(op.id(), item, "sessionExpiryDate");
            if (expiry != null) {
                try {
                    long millis = Long.parseLong(expiry);
                    if (millis > 0) {
                        out.put("expiresAt", Instant.ofEpochMilli(millis).toString());
                    }
                } catch (NumberFormatException | java.time.DateTimeException e) {
                    throw new OpenBankingException(
                            op.id() + ": the provider reported a sessionExpiryDate that is no epoch time");
                }
            }
            consents.add(out);
        }
        return consents;
    }

    /**
     * The normalized state of a consent from Tink's credentials status. The list is the documented set as far as
     * known; a status not on it fails, so that a change shows instead of being mapped to a guess.
     */
    private static String status(Op op, String code) {
        return switch (code) {
            case "UPDATED", "UPDATING" -> Results.LINKED;
            case "CREATED",
                    "AUTHENTICATING",
                    "AWAITING_MOBILE_BANKID_AUTHENTICATION",
                    "AWAITING_SUPPLEMENTAL_INFORMATION",
                    "AWAITING_THIRD_PARTY_APP_AUTHENTICATION" -> Results.PENDING;
            case "SESSION_EXPIRED" -> Results.EXPIRED;
            case "AUTHENTICATION_ERROR", "TEMPORARY_ERROR", "PERMANENT_ERROR", "DELETED", "DISABLED" -> Results.ERROR;
            default ->
                throw new OpenBankingException(op.id() + ": the provider reported the consent status '"
                        + sanitized(code) + "', which this version does not know");
        };
    }

    private static String sanitized(String value) {
        String identifier = Codes.identifier(value);
        return identifier == null ? "(not an identifier)" : identifier;
    }

    /** Higher wins when several consents exist: linked, then pending, expired, error. */
    private static int rank(String status) {
        return switch (status) {
            case Results.LINKED -> 4;
            case Results.PENDING -> 3;
            case Results.EXPIRED -> 2;
            default -> 1;
        };
    }

    /** Passes when a consent is linked (and, with an account, holds it); otherwise says why not. */
    private void requireLinkedConsent(Op op, List<Map<String, Object>> consents, String accountId) {
        boolean expired = false;
        for (Map<String, Object> consent : consents) {
            boolean holds = accountId == null
                    || Doc.requiredStrings(op.id(), consent, "accountIds").contains(accountId);
            if (!holds) {
                continue;
            }
            if (Results.LINKED.equals(consent.get("status"))) {
                return;
            }
            expired |= Results.EXPIRED.equals(consent.get("status"));
        }
        if (accountId != null
                && consents.stream()
                        .noneMatch(c ->
                                Doc.requiredStrings(op.id(), c, "accountIds").contains(accountId))) {
            throw new OpenBankingException(
                    op.id() + ": the account '" + accountId + "' does not belong to the consent");
        }
        if (expired) {
            throw new OpenBankingConsentException(
                    Kind.CONSENT_EXPIRED, op.id() + ": the consent has expired; renew it");
        }
        throw new OpenBankingConsentException(
                Kind.CONSENT_NOT_GRANTED, op.id() + ": the end user has not granted a usable consent");
    }

    /** The consent to report on: the named one, else the linked (or expired) one that expires first. */
    private Map<String, Object> pickConsent(Op op, List<Map<String, Object>> consents, String credentialsId) {
        Map<String, Object> best = null;
        for (Map<String, Object> consent : consents) {
            if (credentialsId != null) {
                if (credentialsId.equals(consent.get("credentialsId"))) {
                    best = consent;
                    break;
                }
                continue;
            }
            Object status = consent.get("status");
            if (!(Results.LINKED.equals(status) || Results.EXPIRED.equals(status))
                    || !consent.containsKey("expiresAt")) {
                continue;
            }
            if (best == null || ((String) consent.get("expiresAt")).compareTo((String) best.get("expiresAt")) < 0) {
                best = consent;
            }
        }
        if (best == null) {
            throw new OpenBankingConsentException(
                    Kind.CONSENT_NOT_GRANTED,
                    op.id() + ": no consent"
                            + (credentialsId == null
                                    ? " with a session expiry"
                                    : " with credentialsId '" + credentialsId + "'")
                            + " was found for the user");
        }
        if (!best.containsKey("expiresAt")) {
            throw new OpenBankingException(op.id() + ": the provider reports no session expiry for this consent");
        }
        return best;
    }

    // ---- tokens

    private String token(Op op, Auth auth) {
        if (auth.user() == null) {
            return clientTokens.get(op, auth.clientScope(), () -> fetchClientToken(op, auth.clientScope()));
        }
        return userTokens.get(op, auth.user(), () -> fetchUserToken(op, auth.user()));
    }

    private void forget(Auth auth, String token) {
        if (auth.user() == null) {
            clientTokens.forget(auth.clientScope(), token);
        } else {
            userTokens.forget(auth.user(), token);
        }
    }

    /**
     * Sends a request with the token of {@code auth}; a {@code 401} drops that token and repeats the request once with
     * a new one, a second {@code 401} fails.
     */
    private Http.Reply authorized(Op op, Auth auth, Function<String, Http.Request> request) {
        for (int attempt = 0; ; attempt++) {
            String token = token(op, auth);
            try {
                return op.http().send(op.id(), request.apply(token), op.deadline());
            } catch (OpenBankingApiException e) {
                if (e.httpStatus() != 401 || attempt > 0) {
                    throw e;
                }
                LOG.info(
                        "{}: the provider rejected the {} token; requesting a new one once",
                        op.id(),
                        auth.user() == null ? "client" : "user");
                forget(auth, token);
            }
        }
    }

    private TokenCache.Token fetchClientToken(Op op, String scope) {
        List<Map.Entry<String, String>> form = new ArrayList<>();
        form.add(entry("client_id", config.getClientId()));
        form.add(entry("client_secret", config.getClientSecret()));
        form.add(entry("grant_type", "client_credentials"));
        form.add(entry("scope", scope));
        return tokenCall(op, form, op.clock().instant());
    }

    private TokenCache.Token fetchUserToken(Op op, String externalUserId) {
        String code;
        try {
            code = grantCode(
                    op,
                    Auth.client("authorization:grant"),
                    externalUserId,
                    DATA_SCOPE,
                    "/api/v1/oauth/authorization-grant");
        } catch (OpenBankingApiException e) {
            if (e.httpStatus() == 404) {
                throw new OpenBankingConsentException(
                        Kind.CONSENT_NOT_GRANTED,
                        op.id() + ": no user exists for this consentId; create the consent first");
            }
            throw e;
        }
        List<Map.Entry<String, String>> form = new ArrayList<>();
        form.add(entry("code", code));
        form.add(entry("client_id", config.getClientId()));
        form.add(entry("client_secret", config.getClientSecret()));
        form.add(entry("grant_type", "authorization_code"));
        return tokenCall(op, form, op.clock().instant());
    }

    private String delegatedCode(Op op, Auth client, String externalUserId) {
        return grantCode(op, client, externalUserId, LINK_SCOPE, "/api/v1/oauth/authorization-grant/delegate");
    }

    private String grantCode(Op op, Auth client, String externalUserId, String scope, String path) {
        List<Map.Entry<String, String>> form = new ArrayList<>();
        form.add(entry("external_user_id", externalUserId));
        form.add(entry("scope", scope));
        if (path.endsWith("/delegate")) {
            form.add(entry("response_type", "code"));
            form.add(entry("actor_client_id", ACTOR_CLIENT_ID));
        }
        String body = Http.form(form);
        Map<String, Object> answer = authorized(
                        op,
                        client,
                        token -> new Http.Request(
                                "POST",
                                URI.create(base + path),
                                bearer(token),
                                body,
                                "application/x-www-form-urlencoded",
                                true,
                                Set.of()))
                .body();
        return Doc.requiredText(op.id(), answer, "code");
    }

    private TokenCache.Token tokenCall(Op op, List<Map.Entry<String, String>> form, Instant now) {
        Map<String, Object> body = op.http()
                .send(
                        op.id(),
                        new Http.Request(
                                "POST",
                                URI.create(base + "/api/v1/oauth/token"),
                                Map.of(),
                                Http.form(form),
                                "application/x-www-form-urlencoded",
                                true,
                                Set.of()),
                        op.deadline())
                .body();
        String value = Doc.requiredText(op.id(), body, "access_token");
        String seconds = Doc.requiredText(op.id(), body, "expires_in");
        try {
            return new TokenCache.Token(value, now.plusSeconds(Long.parseLong(seconds)));
        } catch (NumberFormatException e) {
            throw new OpenBankingException(op.id() + ": the provider reported an expires_in that is no whole number");
        }
    }

    // ---- helpers

    private Http.Reply get(Op op, Auth auth, String path) {
        return authorized(
                op,
                auth,
                token -> new Http.Request("GET", URI.create(base + path), bearer(token), null, null, true, Set.of()));
    }

    private static Map<String, String> bearer(String token) {
        return Map.of("Authorization", "Bearer " + token);
    }

    private static Map.Entry<String, String> entry(String key, String value) {
        return new AbstractMap.SimpleImmutableEntry<>(key, value);
    }

    private String externalUser(Op op, String value, String parameter) {
        if (!EXTERNAL_USER.matcher(value).matches()) {
            throw new OpenBankingException(op.id() + ": parameter '" + parameter
                    + "' must be 1 to 64 characters of a-z, 0-9 and '-' (Tink's external user id)");
        }
        return value;
    }

    /**
     * The external user id of a consent created without an explicit {@code reference}: the SHA-256 (64 hex
     * characters, within Tink's {@code a-z 0-9 -}) of the job's idempotency key. The retry of the job derives the
     * same id and so finds its own user (a {@code 409}); another job, and so another applicant, never gets it.
     */
    private static String derivedExternalUser(Op op) {
        String key = op.call().idempotencyKey();
        if (key == null) {
            throw new OpenBankingException(op.id() + ": no 'reference' given and none can be derived: "
                    + op.call().missingKeyReason());
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", e);
        }
    }

    private Map<String, Object> result() {
        Map<String, Object> result = Results.map();
        result.put("provider", name());
        return result;
    }
}
