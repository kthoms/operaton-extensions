/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.variableencryption.internal;

import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.interceptor.Command;
import org.operaton.bpm.engine.impl.interceptor.CommandInterceptor;

/**
 * Runs before every command once the encryption is installed and fails the command when the registry or the
 * fallback factory is no longer the encrypting one. A plugin that replaces them after the installer (and a job that
 * runs between the engine's start and the check in {@code postProcessEngineBuild}) can therefore not store a
 * variable unencrypted: the command fails instead. Two reference comparisons per command. Not API.
 */
public final class InstallationGuardInterceptor extends CommandInterceptor {

    private final VariableEncryptor encryptor;
    private final ProcessEngineConfigurationImpl configuration;

    /**
     * Creates the guard.
     *
     * @param encryptor the encryptor that must be installed
     * @param configuration the configuration of the engine whose commands are guarded
     */
    public InstallationGuardInterceptor(VariableEncryptor encryptor, ProcessEngineConfigurationImpl configuration) {
        this.encryptor = encryptor;
        this.configuration = configuration;
    }

    @Override
    public <T> T execute(Command<T> command) {
        if (encryptor.armed()) {
            encryptor.verifyInstalled(configuration);
        }
        return next.execute(command);
    }
}
