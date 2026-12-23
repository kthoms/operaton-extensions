/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap.example;

import io.github.kthoms.operaton.connector.ldap.LdapDns;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Naming rules of the company directory, available to the process model as {@code ${directory.userDn(uid)}}. */
@Component("directory")
public class Directory {

    private final String peopleDn;

    public Directory(@Value("${example.directory.people-dn}") String peopleDn) {
        this.peopleDn = peopleDn;
    }

    /** The DN of an employee. The uid comes from a form, so it is escaped instead of concatenated into the DN. */
    public String userDn(String uid) {
        return LdapDns.child(peopleDn, "uid", uid);
    }
}
