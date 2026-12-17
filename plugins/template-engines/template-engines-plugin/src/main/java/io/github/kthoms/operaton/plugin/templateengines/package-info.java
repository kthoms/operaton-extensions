/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
/**
 * JSR 223 script engines for the template engines Mustache, Velocity and Thymeleaf.
 *
 * <p>The engines are registered through {@code META-INF/services/javax.script.ScriptEngineFactory}: with this jar on
 * the engine's class path, a script task, an input/output parameter or a connector input with
 * {@code scriptFormat="mustache"}, {@code "velocity"}, {@code "thymeleaf"} or {@code "thymeleaf-html"} renders its
 * template with the process variables as the template context. See the extension's README.md.
 */
package io.github.kthoms.operaton.plugin.templateengines;
