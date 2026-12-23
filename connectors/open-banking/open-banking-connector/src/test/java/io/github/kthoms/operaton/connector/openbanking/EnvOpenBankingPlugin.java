/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * The subclass the README shows for a shared engine: {@code bpm-platform.xml} cannot set the plugin's connections
 * (objects), so the subclass builds them from the environment in its constructor and is registered by class name with
 * no properties. The environment is a parameter here only so that the test can supply one.
 */
public class EnvOpenBankingPlugin extends OpenBankingPlugin {

    /** What {@code bpm-platform.xml} instantiates. */
    public EnvOpenBankingPlugin() {
        this(System::getenv);
    }

    EnvOpenBankingPlugin(UnaryOperator<String> env) {
        OpenBankingConfig bank = new OpenBankingConfig();
        bank.setProvider(OpenBankingConfig.Provider.GOCARDLESS);
        bank.setSecretId(env.apply("GOCARDLESS_SECRET_ID"));
        bank.setSecretKey(env.apply("GOCARDLESS_SECRET_KEY"));
        setConnections(Map.of("bank", bank));
    }
}
