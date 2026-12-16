/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
/**
 * Secrets Provider for Operaton: the {@link io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderPlugin}
 * registers the expression function {@code secret(name)}, resolves names from environment variables, a secrets
 * directory or HashiCorp Vault, and refuses to store a secret value in a variable. See the extension's README.md.
 */
package io.github.kthoms.operaton.plugin.secretsprovider;
