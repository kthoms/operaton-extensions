/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
/**
 * Service level deadlines for Operaton processes and user tasks.
 *
 * <p>A process or user task declares {@code sla.duration} as an Operaton extension property; the
 * {@link io.github.kthoms.operaton.plugin.sladeadlines.SlaDeadlinesPlugin} schedules one persisted job with a due date per
 * instance and reports a breach to every {@link io.github.kthoms.operaton.plugin.sladeadlines.SlaBreachListener}.
 */
package io.github.kthoms.operaton.plugin.sladeadlines;
