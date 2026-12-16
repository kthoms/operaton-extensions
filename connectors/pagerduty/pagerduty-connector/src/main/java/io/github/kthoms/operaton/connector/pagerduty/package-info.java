/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
/**
 * The PagerDuty connector: triggers, acknowledges and resolves incidents and sends change events
 * through the PagerDuty Events API v2, as the Operaton Connect connector {@code pagerduty} and as
 * the {@link io.github.kthoms.operaton.connector.pagerduty.delegate.PagerDutyDelegate}.
 *
 * <p>The routing key and the endpoint are engine configuration ({@link
 * io.github.kthoms.operaton.connector.pagerduty.PagerDutyPlugin}), never process input.
 */
package io.github.kthoms.operaton.connector.pagerduty;
