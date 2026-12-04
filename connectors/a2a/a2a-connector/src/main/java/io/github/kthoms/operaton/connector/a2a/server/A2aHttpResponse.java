/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a.server;

import java.util.Map;

/** What the servlet layer writes: status, headers and a JSON body. */
public record A2aHttpResponse(int status, Map<String, String> headers, String body) {}
