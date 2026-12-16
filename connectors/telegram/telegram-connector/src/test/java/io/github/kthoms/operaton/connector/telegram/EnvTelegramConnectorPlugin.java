/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * The subclass the README documents for a shared engine: it builds its bots from environment variables and
 * is named in {@code bpm-platform.xml} with no properties.
 */
public class EnvTelegramConnectorPlugin extends TelegramConnectorPlugin {

    public EnvTelegramConnectorPlugin() {
        this(System::getenv);
    }

    EnvTelegramConnectorPlugin(UnaryOperator<String> env) {
        TelegramBotConfig config = new TelegramBotConfig();
        config.setToken(env.apply("TELEGRAM_BOT_TOKEN"));
        setBots(Map.of("default", config));
    }
}
