/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */

/**
 * The {@code JavaDelegate} path: {@link
 * io.github.kthoms.operaton.connector.airtable.delegate.AirtableDelegate} reads the call parameters
 * from the task's local variables (unknown ones are ignored) and stores the scalar and {@code …Json}
 * results as process variables under {@code resultPrefix} (default {@code airtable}). {@link
 * io.github.kthoms.operaton.connector.airtable.delegate.LongText} keeps texts longer than the
 * account's string-variable-limit storable as JSON object values (ported from CIB seven, see the
 * extension's NOTICE).
 */
package io.github.kthoms.operaton.connector.airtable.delegate;
