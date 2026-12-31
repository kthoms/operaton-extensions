/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * Validation and path encoding of the names a call puts into a request path: database names, document ids, design
 * document and view names, revisions. Every name is checked before any request is sent and encoded as one path
 * segment, so a value can never change the path of a request. Stateless.
 */
final class CouchDbNames {

    /** CouchDB's rule for database names; a leading underscore (system databases) is not allowed. */
    private static final Pattern DATABASE = Pattern.compile("[a-z][a-z0-9_$()+/-]*");

    /** CouchDB refuses longer database names. */
    static final int MAX_DATABASE_LENGTH = 238;

    /**
     * The longest document id the connector accepts, in UTF-8 bytes. CouchDB itself has no limit; the bound keeps every
     * text output (an id echoed back) far below the 2000 characters a string variable holds on every database.
     */
    static final int MAX_ID_BYTES = 512;

    /** A revision as CouchDB writes it: generation, a dash, a hash. */
    private static final Pattern REVISION = Pattern.compile("[1-9][0-9]{0,9}-[0-9A-Za-z]{1,128}");

    /** The longest revision {@link #revision} accepts: 10 digits, the dash and 128 characters. */
    static final int MAX_REVISION_CHARS = 139;

    private CouchDbNames() {}

    /** A valid database name, or an exception naming the rule. */
    static String database(String name) {
        if (name.length() > MAX_DATABASE_LENGTH || !DATABASE.matcher(name).matches() || name.contains("/_")) {
            throw new CouchDbConnectorException("Database name '" + name + "' is not valid: it must start with a"
                    + " lower-case letter and contain only a-z, 0-9 and _$()+-/ (no '_' right after a '/'), at most "
                    + MAX_DATABASE_LENGTH
                    + " characters (system databases such as _users cannot be used)");
        }
        return name;
    }

    /**
     * A valid document id: not blank, at most {@value #MAX_ID_BYTES} bytes, not starting with an underscore (design
     * documents and local documents are managed by deployment tooling, not by processes), without a {@code .},
     * {@code ..} or underscore-led segment between {@code /} and without control characters.
     */
    static String documentId(String what, String id) {
        if (id.isBlank()) {
            throw new CouchDbConnectorException("'" + what + "' must not be blank");
        }
        if (id.startsWith("_")) {
            throw new CouchDbConnectorException("'" + what + "' must not start with '_': design documents and local"
                    + " documents (_design/..., _local/...) are not written or read by this connector");
        }
        checkLength(what, id);
        for (String segment : id.split("/", -1)) {
            if (segment.equals(".") || segment.equals("..")) {
                throw new CouchDbConnectorException("'" + what + "' must not contain a '.' or '..' segment between"
                        + " '/' (a reverse proxy that decodes %2F would resolve it and leave the database)");
            }
            if (segment.startsWith("_")) {
                throw new CouchDbConnectorException("'" + what + "' must not contain a segment starting with '_'"
                        + " after a '/' (_design/... and _local/... are not written or read by this connector)");
            }
        }
        if (id.codePoints().anyMatch(Character::isISOControl)) {
            throw new CouchDbConnectorException("'" + what + "' must not contain control characters");
        }
        return id;
    }

    /** A design document name (with or without the {@code _design/} prefix) or a view name. */
    static String segment(String what, String name) {
        if (name.codePoints().anyMatch(Character::isISOControl)) {
            throw new CouchDbConnectorException("'" + what + "' must not contain control characters");
        }
        String plain = name.trim();
        if (what.equals(CouchDbParameters.DESIGN_DOC) && plain.startsWith("_design/")) {
            plain = plain.substring("_design/".length());
        }
        if (plain.isEmpty() || plain.equals(".") || plain.equals("..") || plain.contains("/")) {
            throw new CouchDbConnectorException(
                    "'" + what + "' must be a name without '/' and not '.' or '..', but is '" + name + "'");
        }
        checkLength(what, plain);
        return plain;
    }

    /** A revision in CouchDB's form {@code <generation>-<hash>}. */
    static String revision(String what, String rev) {
        if (!REVISION.matcher(rev).matches()) {
            throw new CouchDbConnectorException(
                    "'" + what + "' is not a CouchDB revision (expected <generation>-<hash>,"
                            + " such as 1-967a00dff5e02add41819138abb3284d)");
        }
        return rev;
    }

    private static void checkLength(String what, String value) {
        int bytes = value.getBytes(StandardCharsets.UTF_8).length;
        if (bytes > MAX_ID_BYTES) {
            throw new CouchDbConnectorException("'" + what + "' must not be longer than " + MAX_ID_BYTES
                    + " bytes (UTF-8), but has " + bytes + " bytes");
        }
    }

    /** One path segment: every reserved character, {@code /} included, is percent-encoded. */
    static String encode(String segment) {
        return URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
