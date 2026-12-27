/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

import com.unboundid.ldap.sdk.DN;
import com.unboundid.ldap.sdk.LDAPException;
import com.unboundid.ldap.sdk.RDN;

/**
 * Builds distinguished names from untrusted values. A value interpolated into a DN string can add RDNs
 * ({@code a,ou=admins}) or change the entry that is addressed, so every DN that contains process data is built here
 * and not by string concatenation. Filter values are escaped by the connector itself, see {@link LdapFilters}.
 */
public final class LdapDns {

    private LdapDns() {}

    /**
     * The DN of the entry named {@code attribute=value} below {@code parentDn}; the value is escaped as RFC 4514 requires.
     *
     * @throws LdapConnectorException if {@code parentDn} or {@code attribute} is not valid
     */
    public static String child(String parentDn, String attribute, String value) {
        try {
            return new DN(new RDN(attribute, value), new DN(parentDn)).toString();
        } catch (LDAPException | RuntimeException e) {
            throw new LdapConnectorException(
                    "Cannot build a DN for " + attribute + "=<value> below '" + parentDn + "': " + e.getMessage(), e);
        }
    }
}
