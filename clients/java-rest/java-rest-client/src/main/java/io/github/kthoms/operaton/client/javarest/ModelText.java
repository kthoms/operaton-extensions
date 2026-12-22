/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import java.util.Locale;

/**
 * What the generated models need to print themselves without a secret: the {@code toString()} of a model shows {@code *} instead
 * of the value of every field whose name contains {@code password} (in any letter case), for example the password of
 * {@code UserCredentialsDto}. The OpenAPI document does not mark these fields as passwords, so the generator's own switch does not
 * apply.
 */
public final class ModelText {

    private ModelText() {}

    /** True for a field name that holds a password: it contains {@code password} in any letter case. */
    public static boolean isSecret(String fieldName) {
        return fieldName.toLowerCase(Locale.ROOT).contains("password");
    }
}
