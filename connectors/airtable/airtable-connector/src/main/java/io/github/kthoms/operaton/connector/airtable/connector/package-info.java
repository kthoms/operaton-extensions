/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */

/**
 * The Operaton Connect connector {@code airtable}: {@link
 * io.github.kthoms.operaton.connector.airtable.connector.AirtableConnector}, registered through the
 * Connect SPI by {@link io.github.kthoms.operaton.connector.airtable.connector.AirtableConnectorProvider}.
 * A call takes the connector's input parameters (the {@code operation} and its parameters, strictly:
 * an unknown parameter fails the call), runs it on the named account of the engine's {@link
 * io.github.kthoms.operaton.connector.airtable.AirtablePlugin} and returns the result map for the
 * output mapping.
 */
package io.github.kthoms.operaton.connector.airtable.connector;
