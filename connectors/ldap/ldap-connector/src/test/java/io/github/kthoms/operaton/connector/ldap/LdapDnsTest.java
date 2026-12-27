/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.unboundid.ldap.sdk.DN;
import org.junit.jupiter.api.Test;

class LdapDnsTest {

    private static final String PEOPLE = "ou=people,dc=example,dc=org";

    @Test
    void buildsAChildDn() {
        assertThat(LdapDns.child(PEOPLE, "uid", "alice")).isEqualTo("uid=alice," + PEOPLE);
    }

    @Test
    void aValueCannotAddRdnsOrChangeTheParent() throws Exception {
        String dn = LdapDns.child(PEOPLE, "uid", "eve,ou=admins");

        assertThat(dn).isEqualTo("uid=eve\\,ou=admins," + PEOPLE);
        assertThat(new DN(dn).getRDNs()).hasSize(4);
        assertThat(new DN(dn).getParent()).isEqualTo(new DN(PEOPLE));
    }

    @Test
    void escapesPlusEqualsBackslashAndQuotes() throws Exception {
        String dn = LdapDns.child(PEOPLE, "cn", "a+b=c\\d\"e;f<g>h");

        assertThat(new DN(dn).getParent()).isEqualTo(new DN(PEOPLE));
        assertThat(new DN(dn).getRDN().getAttributeValues()).containsExactly("a+b=c\\d\"e;f<g>h");
    }

    @Test
    void anInvalidParentFails() {
        assertThatThrownBy(() -> LdapDns.child("not a dn", "uid", "x"))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("Cannot build a DN");
    }
}
