/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

import com.unboundid.ldap.sdk.Attribute;
import com.unboundid.ldap.sdk.DN;
import com.unboundid.ldap.sdk.DereferencePolicy;
import com.unboundid.ldap.sdk.Entry;
import com.unboundid.ldap.sdk.Filter;
import com.unboundid.ldap.sdk.LDAPConnection;
import com.unboundid.ldap.sdk.LDAPConnectionPool;
import com.unboundid.ldap.sdk.LDAPException;
import com.unboundid.ldap.sdk.LDAPSearchException;
import com.unboundid.ldap.sdk.Modification;
import com.unboundid.ldap.sdk.ModificationType;
import com.unboundid.ldap.sdk.ResultCode;
import com.unboundid.ldap.sdk.SearchRequest;
import com.unboundid.ldap.sdk.SearchResult;
import com.unboundid.ldap.sdk.SearchResultEntry;
import com.unboundid.ldap.sdk.SearchScope;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * The six directory operations of the connector. Stateless and thread-safe; the pools are in the
 * {@link LdapConnectionRegistry}. Every operation takes the connector inputs and returns the output parameters.
 */
public final class LdapOperations {

    /** The operations, by connector id. */
    public enum Operation {
        SEARCH("ldap-search"),
        READ("ldap-read"),
        ADD("ldap-add"),
        MODIFY("ldap-modify"),
        DELETE("ldap-delete"),
        AUTHENTICATE("ldap-authenticate");

        private final String connectorId;

        Operation(String connectorId) {
            this.connectorId = connectorId;
        }

        public String connectorId() {
            return connectorId;
        }
    }

    private static final String[] NO_ATTRIBUTES = new String[0];

    private final LdapConnectionRegistry registry;
    private final LdapSecrets secrets;

    /** Operations that read secret variables from the activity the engine is executing. */
    public LdapOperations(LdapConnectionRegistry registry) {
        this(registry, LdapSecrets.FROM_EXECUTION);
    }

    /** Operations with another source for secret variables (outside an engine, or in tests). */
    public LdapOperations(LdapConnectionRegistry registry, LdapSecrets secrets) {
        this.registry = registry;
        this.secrets = secrets;
    }

    /** The operations on the connections of the current engine (or the shared registry). */
    public static LdapOperations current() {
        return new LdapOperations(LdapConnectors.current());
    }

    /**
     * Runs an operation.
     *
     * @return the output parameters of the connector
     * @throws LdapConnectorException if the input is invalid or the directory refuses the operation
     * @throws BpmnError if the operation failed in a way the input maps to a modelled error code
     */
    public Map<String, Object> execute(Operation operation, Map<String, Object> inputs) {
        LdapParameters in = new LdapParameters(inputs);
        String connection = in.text(LdapParameters.CONNECTION) == null
                ? LdapConnectionRegistry.DEFAULT_NAME
                : in.text(LdapParameters.CONNECTION);
        LDAPConnectionPool pool = registry.pool(connection);
        LdapConnectionProperties settings = registry.settings(connection);
        return switch (operation) {
            case SEARCH -> search(pool, settings, in);
            case READ -> read(pool, in);
            case ADD -> add(pool, in);
            case MODIFY -> modify(pool, in);
            case DELETE -> delete(pool, in);
            case AUTHENTICATE -> authenticate(pool, settings, in);
        };
    }

    // ---- search ----

    private Map<String, Object> search(LDAPConnectionPool pool, LdapConnectionProperties settings, LdapParameters in) {
        Filter filter = filter(in);
        List<String> requested = in.stringList(LdapParameters.ATTRIBUTES);
        SearchOutcome outcome = runSearch(
                pool, searchRequest(settings, in, filter, requested, null), in.bool(LdapParameters.TRUNCATE, false));

        boolean singleValues = in.bool(LdapParameters.SINGLE_VALUES, false);
        List<Map<String, Object>> entries = new ArrayList<>();
        outcome.entries().forEach(e -> entries.add(LdapEntries.toMap(e, singleValues, requested)));

        Object result;
        String format = in.text(LdapParameters.RESULT_FORMAT) == null
                ? "LIST"
                : in.text(LdapParameters.RESULT_FORMAT).toUpperCase(Locale.ROOT);
        switch (format) {
            case "LIST" -> result = entries;
            case "SINGLE_ENTRY" -> {
                if (entries.size() > 1) {
                    throw new LdapConnectorException("LDAP search with resultFormat SINGLE_ENTRY matched "
                            + entries.size() + " entries for filter " + filter + "; expected at most one");
                }
                result = entries.isEmpty() ? null : entries.get(0);
            }
            default ->
                throw new LdapConnectorException(
                        "Unknown resultFormat '" + format + "'; supported: LIST, SINGLE_ENTRY");
        }
        if (entries.isEmpty()) {
            String errorCode = in.text(LdapParameters.EMPTY_RESULT_ERROR_CODE);
            if (errorCode != null) {
                throw new BpmnError(errorCode, "The LDAP search matched no entries: " + filter);
            }
            if (!in.bool(LdapParameters.ALLOW_EMPTY, true)) {
                throw new LdapConnectorException("The LDAP search matched no entries: " + filter);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("result", result);
        out.put("entryCount", entries.size());
        out.put("truncated", outcome.truncated());
        out.put("referenceCount", outcome.referenceCount());
        return out;
    }

    private static SearchRequest searchRequest(
            LdapConnectionProperties settings,
            LdapParameters in,
            Filter filter,
            List<String> attributes,
            Integer sizeLimitOverride) {
        String base = in.text(LdapParameters.BASE) == null ? settings.getBaseDn() : in.text(LdapParameters.BASE);
        if (base == null) {
            throw new LdapConnectorException(
                    "No search base: set the 'base' input or the connection's base-dn (use an empty base-dn"
                            + " explicitly for the root DSE)");
        }
        Integer sizeLimit =
                sizeLimitOverride != null ? sizeLimitOverride : in.nonNegativeInt(LdapParameters.SIZE_LIMIT);
        Integer timeLimit = in.nonNegativeInt(LdapParameters.TIME_LIMIT);
        return new SearchRequest(
                base,
                scope(in.text(LdapParameters.SCOPE)),
                DereferencePolicy.NEVER,
                sizeLimit == null ? settings.getDefaultSizeLimit() : sizeLimit,
                timeLimit == null ? (int) settings.getDefaultTimeLimit().toSeconds() : timeLimit,
                false,
                filter,
                attributes.toArray(NO_ATTRIBUTES));
    }

    /**
     * The result of a search: the entries, whether it was cut at the size limit, and the number of search result
     * references (continuation references to other servers, which are not followed and not part of the entries).
     */
    private record SearchOutcome(List<SearchResultEntry> entries, boolean truncated, int referenceCount) {}

    private static SearchOutcome runSearch(LDAPConnectionPool pool, SearchRequest request, boolean truncate) {
        try {
            SearchResult result = pool.search(request);
            return new SearchOutcome(result.getSearchEntries(), false, result.getReferenceCount());
        } catch (LDAPSearchException e) {
            if (e.getResultCode() == ResultCode.SIZE_LIMIT_EXCEEDED && truncate) {
                return new SearchOutcome(e.getSearchEntries(), true, e.getReferenceCount());
            }
            if (e.getResultCode() == ResultCode.SIZE_LIMIT_EXCEEDED) {
                throw new LdapConnectorException(
                        "LDAP search matched more than " + request.getSizeLimit() + " entries (size limit); narrow the"
                                + " filter, raise 'sizeLimit' or set 'truncate' to true to accept a partial result",
                        e);
            }
            if (e.getResultCode() == ResultCode.NO_SUCH_OBJECT) {
                throw new LdapConnectorException(
                        "LDAP search base '" + request.getBaseDN() + "' does not exist: " + e.getDiagnosticMessage(),
                        e);
            }
            throw LdapConnectorException.of("search in '" + request.getBaseDN() + "'", e);
        }
    }

    private static SearchScope scope(String scope) {
        if (scope == null) {
            return SearchScope.SUB;
        }
        return switch (scope.toLowerCase(Locale.ROOT)) {
            case "base" -> SearchScope.BASE;
            case "one" -> SearchScope.ONE;
            case "sub" -> SearchScope.SUB;
            default -> throw new LdapConnectorException("Unknown scope '" + scope + "'; supported: base, one, sub");
        };
    }

    private static Filter filter(LdapParameters in) {
        return LdapFilters.bind(
                in.requiredText(LdapParameters.FILTER),
                in.filterParameters(),
                in.bool(LdapParameters.ESCAPE_FILTER_VALUES, true));
    }

    // ---- read ----

    private Map<String, Object> read(LDAPConnectionPool pool, LdapParameters in) {
        String dn = dn(in);
        SearchResultEntry entry;
        List<String> requested = in.stringList(LdapParameters.ATTRIBUTES);
        try {
            entry = pool.getEntry(dn, requested.toArray(NO_ATTRIBUTES));
        } catch (LDAPException e) {
            throw LdapConnectorException.of("read of '" + dn + "'", e);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        if (entry == null) {
            missing(in, "read", dn);
            out.put("result", null);
            out.put("found", false);
            return out;
        }
        out.put("result", LdapEntries.toMap(entry, in.bool(LdapParameters.SINGLE_VALUES, false), requested));
        out.put("found", true);
        return out;
    }

    // ---- add ----

    private Map<String, Object> add(LDAPConnectionPool pool, LdapParameters in) {
        String dn = dn(in);
        Map<String, Object> values = new LinkedHashMap<>(in.map(LdapParameters.ATTRIBUTES));
        secretValues(in, LdapParameters.SECRET_ATTRIBUTES).forEach((attribute, secret) -> {
            if (values.keySet().stream().anyMatch(name -> name.equalsIgnoreCase(attribute))) {
                throw new LdapConnectorException("Attribute '" + attribute + "' is in both '"
                        + LdapParameters.ATTRIBUTES + "' and '" + LdapParameters.SECRET_ATTRIBUTES + "'");
            }
            values.put(attribute, secret);
        });
        List<Attribute> attributes = LdapEntries.toAttributes(LdapParameters.ATTRIBUTES, values);
        try {
            write(pool, connection -> connection.add(new Entry(dn, attributes)));
        } catch (LDAPException e) {
            String errorCode = in.text(LdapParameters.ALREADY_EXISTS_ERROR_CODE);
            if (e.getResultCode() == ResultCode.ENTRY_ALREADY_EXISTS && errorCode != null) {
                throw new BpmnError(errorCode, "The LDAP entry '" + dn + "' already exists");
            }
            throw LdapConnectorException.of("add of '" + dn + "'", e);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dn", dn);
        return out;
    }

    // ---- modify ----

    private Map<String, Object> modify(LDAPConnectionPool pool, LdapParameters in) {
        String dn = dn(in);
        List<Modification> modifications = modifications(in);
        secretValues(in, LdapParameters.REPLACE_SECRETS)
                .forEach((attribute, secret) -> modifications.add(modification(
                        LdapParameters.REPLACE_SECRETS,
                        "replace",
                        attribute,
                        LdapEntries.toValueBytes(LdapParameters.REPLACE_SECRETS, attribute, secret))));
        if (modifications.isEmpty()) {
            // checked before anything is sent: an empty Modify is a server error, not a reason to drop a connection
            throw new LdapConnectorException("ldap-modify needs at least one change in 'modifications', 'add',"
                    + " 'replace', 'remove' or 'replaceSecrets' (the inputs given are empty)");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        try {
            write(pool, connection -> connection.modify(dn, modifications));
        } catch (LDAPException e) {
            if (e.getResultCode() == ResultCode.NO_SUCH_OBJECT) {
                missing(in, "modify", dn);
                out.put("modified", false);
                return out;
            }
            throw LdapConnectorException.of("modify of '" + dn + "'", e);
        }
        out.put("modified", true);
        return out;
    }

    /**
     * The modifications of the call: the {@code modifications} list (maps with {@code operation} add, replace or
     * remove, {@code attribute} and {@code values}) followed by the {@code add}, {@code replace} and {@code remove}
     * shorthand inputs, in that order.
     */
    static List<Modification> modifications(LdapParameters in) {
        List<Modification> result = new ArrayList<>();
        List<Map<String, Object>> listed = in.mapList(LdapParameters.MODIFICATIONS);
        for (int i = 0; i < listed.size(); i++) {
            Map<String, Object> m = listed.get(i);
            Object operation = m.get("operation");
            Object attribute = m.get("attribute");
            if (operation == null || attribute == null) {
                // never print the element: its values may be a password
                throw new LdapConnectorException("Element " + i + " of 'modifications' needs 'operation' and"
                        + " 'attribute' (keys present: " + m.keySet() + ")");
            }
            byte[][] values = m.containsKey("values")
                    ? LdapEntries.toValueBytes(LdapParameters.MODIFICATIONS, attribute.toString(), m.get("values"))
                    : absentValues(operation.toString(), attribute.toString(), LdapParameters.MODIFICATIONS);
            result.add(modification(LdapParameters.MODIFICATIONS, operation.toString(), attribute.toString(), values));
        }
        in.map(LdapParameters.ADD)
                .forEach((attribute, values) -> result.add(modification(
                        LdapParameters.ADD,
                        "add",
                        attribute,
                        LdapEntries.toValueBytes(LdapParameters.ADD, attribute, values))));
        in.map(LdapParameters.REPLACE)
                .forEach((attribute, values) -> result.add(modification(
                        LdapParameters.REPLACE,
                        "replace",
                        attribute,
                        LdapEntries.toValueBytes(LdapParameters.REPLACE, attribute, values))));
        Object remove = in.get(LdapParameters.REMOVE);
        if (remove instanceof Map<?, ?>) {
            in.map(LdapParameters.REMOVE)
                    .forEach((attribute, values) -> result.add(modification(
                            LdapParameters.REMOVE,
                            "remove",
                            attribute,
                            LdapEntries.toValueBytes(LdapParameters.REMOVE, attribute, values))));
        } else {
            for (String attribute : in.stringList(LdapParameters.REMOVE)) {
                result.add(modification(LdapParameters.REMOVE, "remove", attribute, new byte[0][]));
            }
        }
        return result;
    }

    /** A {@code modifications} element without a {@code values} key: only a remove (of the whole attribute) may do so. */
    private static byte[][] absentValues(String operation, String attribute, String input) {
        if (operation.equalsIgnoreCase("remove") || operation.equalsIgnoreCase("delete")) {
            return new byte[0][];
        }
        throw new LdapConnectorException("Modification '" + operation + "' of attribute '" + attribute + "' in input '"
                + input + "' has no 'values'; to delete an attribute use remove, or give an explicit empty list");
    }

    private static Modification modification(String input, String operation, String attribute, byte[][] values) {
        ModificationType type = switch (operation.toLowerCase(Locale.ROOT)) {
            case "add" -> ModificationType.ADD;
            case "replace" -> ModificationType.REPLACE;
            case "remove", "delete" -> ModificationType.DELETE;
            default ->
                throw new LdapConnectorException("Unknown modification operation '" + operation + "' in input '" + input
                        + "'; supported: add, replace, remove");
        };
        if (type == ModificationType.ADD && values.length == 0) {
            throw new LdapConnectorException("Adding attribute '" + attribute + "' needs at least one value");
        }
        return new Modification(type, attribute, values);
    }

    // ---- delete ----

    private Map<String, Object> delete(LDAPConnectionPool pool, LdapParameters in) {
        String dn = dn(in);
        Map<String, Object> out = new LinkedHashMap<>();
        try {
            if (in.bool(LdapParameters.RECURSIVE, false)) {
                deleteSubtree(pool, dn);
            } else {
                write(pool, connection -> connection.delete(dn));
            }
        } catch (LDAPException e) {
            if (e.getResultCode() == ResultCode.NO_SUCH_OBJECT) {
                missing(in, "delete", dn);
                out.put("deleted", false);
                return out;
            }
            if (e.getResultCode() == ResultCode.NOT_ALLOWED_ON_NONLEAF) {
                throw new LdapConnectorException(
                        "LDAP delete of '" + dn + "' failed: the entry has children; set 'recursive' to true to delete"
                                + " the whole subtree",
                        e);
            }
            throw LdapConnectorException.of("delete of '" + dn + "'", e);
        }
        out.put("deleted", true);
        return out;
    }

    /**
     * Deletes the entry and everything below it, deepest entries first. A {@code noSuchObject} for the base (the
     * search) propagates; one for an entry that was listed and is gone by the time it is deleted (deleted
     * concurrently) means the goal is reached for that entry and is ignored.
     */
    private static void deleteSubtree(LDAPConnectionPool pool, String dn) throws LDAPException {
        List<SearchResultEntry> entries = pool.search(new SearchRequest(
                        dn,
                        SearchScope.SUB,
                        DereferencePolicy.NEVER,
                        0,
                        0,
                        false,
                        Filter.createPresenceFilter("objectClass"),
                        "1.1"))
                .getSearchEntries();
        List<DN> dns = new ArrayList<>();
        for (SearchResultEntry entry : entries) {
            dns.add(entry.getParsedDN());
        }
        dns.sort(Comparator.comparingInt((DN d) -> d.getRDNs().length).reversed());
        for (DN current : dns) {
            try {
                write(pool, connection -> connection.delete(current.toString()));
            } catch (LDAPException e) {
                if (e.getResultCode() != ResultCode.NO_SUCH_OBJECT) {
                    throw e;
                }
            }
        }
    }

    // ---- authenticate ----

    private Map<String, Object> authenticate(
            LDAPConnectionPool pool, LdapConnectionProperties settings, LdapParameters in) {
        Object passwordInput = in.get(LdapParameters.PASSWORD);
        String passwordVariable = in.text(LdapParameters.PASSWORD_VARIABLE);
        if (passwordInput != null && passwordVariable != null) {
            throw new LdapConnectorException(
                    "Give either 'password' or 'passwordVariable' to ldap-authenticate, not both");
        }
        String password = passwordVariable != null
                ? secrets.secret(passwordVariable)
                : passwordInput == null ? null : passwordInput.toString();
        if (password == null || password.isEmpty()) {
            // A simple bind with an empty password is an anonymous bind and succeeds on most servers.
            throw new LdapConnectorException(
                    "Input 'passwordVariable' (or 'password') is required and must not be empty: an empty password would bind"
                            + " anonymously");
        }
        String dn;
        if (in.has(LdapParameters.DN)) {
            dn = dn(in);
        } else if (in.has(LdapParameters.FILTER)) {
            List<SearchResultEntry> found = runSearch(
                            pool, searchRequest(settings, in, filter(in), List.of("1.1"), 2), true)
                    .entries();
            if (found.size() > 1) {
                throw new LdapConnectorException(
                        "ldap-authenticate: the filter matched more than one entry; it must identify a single user");
            }
            dn = found.isEmpty() ? null : found.get(0).getDN();
        } else {
            throw new LdapConnectorException("ldap-authenticate needs 'dn' or 'filter' to identify the user");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dn", dn);
        if (dn == null) {
            out.put("authenticated", false);
            return out;
        }
        try {
            pool.bindAndRevertAuthentication(dn, password);
            out.put("authenticated", true);
        } catch (LDAPException e) {
            if (e.getResultCode() == ResultCode.INVALID_CREDENTIALS || e.getResultCode() == ResultCode.NO_SUCH_OBJECT) {
                out.put("authenticated", false);
            } else {
                throw LdapConnectorException.of("bind as '" + dn + "'", e);
            }
        }
        return out;
    }

    // ---- shared ----

    /** Attribute name to secret value for an input that maps attribute names to names of transient variables. */
    private Map<String, Object> secretValues(LdapParameters in, String input) {
        Map<String, Object> result = new LinkedHashMap<>();
        in.map(input).forEach((attribute, variable) -> {
            if (variable == null || variable.toString().isBlank()) {
                throw new LdapConnectorException(
                        "Input '" + input + "' maps attribute '" + attribute + "' to no variable name");
            }
            result.put(attribute, secrets.secret(variable.toString()));
        });
        return result;
    }

    private interface LdapWrite {
        void run(LDAPConnection connection) throws LDAPException;
    }

    /**
     * Runs a write on a connection taken from the pool, and releases it as defunct when the write failed so that the
     * pool replaces it. The pool does not resend failed requests (see the registry), so a write is sent at most once
     * per call.
     */
    private static void write(LDAPConnectionPool pool, LdapWrite write) throws LDAPException {
        LDAPConnection connection = pool.getConnection();
        boolean released = false;
        try {
            write.run(connection);
            pool.releaseConnection(connection);
            released = true;
        } catch (LDAPException e) {
            pool.releaseConnectionAfterException(connection, e);
            released = true;
            throw e;
        } finally {
            if (!released) {
                // anything else went wrong: the state of the connection is unknown, do not reuse it
                pool.releaseDefunctConnection(connection);
            }
        }
    }

    private static String dn(LdapParameters in) {
        String dn = in.requiredText(LdapParameters.DN);
        try {
            return new DN(dn).toString();
        } catch (LDAPException e) {
            throw new LdapConnectorException(
                    "Input 'dn' is not a valid distinguished name: '" + dn + "': " + e.getMessage(), e);
        }
    }

    /** Handles an absent entry: modelled error, failure, or (when allowed) returns. */
    private static void missing(LdapParameters in, String operation, String dn) {
        String errorCode = in.text(LdapParameters.NOT_FOUND_ERROR_CODE);
        if (errorCode != null) {
            throw new BpmnError(errorCode, "The LDAP entry '" + dn + "' does not exist");
        }
        if (!in.bool(LdapParameters.ALLOW_MISSING, false)) {
            throw new LdapConnectorException("LDAP " + operation + " of '" + dn + "' failed: the entry does not exist"
                    + " (set 'allowMissing' to true or 'notFoundErrorCode' to model it)");
        }
    }
}
