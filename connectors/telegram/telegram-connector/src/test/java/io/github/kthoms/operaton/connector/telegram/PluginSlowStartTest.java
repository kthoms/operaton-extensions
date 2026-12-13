/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.kthoms.operaton.connector.telegram.TelegramBotConfig.InboundMode;
import io.github.kthoms.operaton.connector.telegram.inbound.InboundRoute;
import io.github.kthoms.operaton.connector.telegram.inbound.UpdateType;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;

/**
 * An inbound start that blocks while it registers a webhook (the Bot API answers slowly) must not block the registry
 * lookup, a webhook delivery lookup or a connector call of another bot of the same plugin.
 */
class PluginSlowStartTest {

    private FakeBotApi api;
    private ProcessEngine engine;
    private TelegramConnectorPlugin plugin;

    @AfterEach
    void shutDown() {
        plugin.close();
        engine.close();
        api.close();
    }

    /** A route for a bot, so that the bot may take part in the inbound side; the tests send it no update. */
    private static InboundRoute routeFor(String bot) {
        InboundRoute route = InboundSupport.route("route-" + bot, UpdateType.MESSAGE);
        route.setBot(bot);
        route.setTextPattern("/never");
        route.setAllowedChatIds(List.of(42L));
        route.setStartProcess("never-deployed");
        return route;
    }

    @Test
    void aCallAndTheRegistryLookupAreNotBlockedWhileTheInboundSideStarts() throws Exception {
        api = new FakeBotApi();
        TelegramBotConfig slow = Engines.bot(api, "222:slow-token");
        slow.setInboundMode(InboundMode.WEBHOOK);
        slow.setWebhookSecretToken("s3cret_token-1");
        slow.setWebhookUrl("https://bots.example/telegram/webhook/slow");
        TelegramBotConfig main = Engines.bot(api, "111:main-token");
        // the Bot API holds the webhook registration for 3.5 s (the request timeout is 5 s)
        api.script("setWebhook", 200, "{\"ok\":true,\"result\":true}", 3_500);
        Map<String, TelegramBotConfig> bots = new LinkedHashMap<>();
        bots.put("slow", slow);
        bots.put("main", main);
        plugin = Engines.plugin(bots, List.of(routeFor("slow")));
        plugin.setDefaultBot("main");
        plugin.setAutoStartInbound(false);
        engine = Engines.build(plugin);
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/telegram-call.bpmn")
                .deploy();

        AtomicReference<Throwable> startFailure = new AtomicReference<>();
        Thread starter = new Thread(
                () -> {
                    try {
                        plugin.startInbound(engine);
                    } catch (RuntimeException e) {
                        startFailure.set(e);
                    }
                },
                "test-starter");
        starter.setDaemon(true);
        starter.start();
        // the webhook handler is registered before the registration call, and that call is blocked
        await().atMost(Duration.ofSeconds(30))
                .until(() -> plugin.webhookHandler("slow").isPresent());
        await().atMost(Duration.ofSeconds(30))
                .until(() -> !api.calls("setWebhook").isEmpty());
        assertThat(starter.isAlive()).isTrue();

        assertTimeoutPreemptively(Duration.ofSeconds(4), () -> {
            assertThat(plugin.getRegistry().names()).containsExactly("slow", "main");
            assertThat(plugin.poller("main")).isEmpty();
            // a connector call inside the engine needs the registry through the plugin
            Map<String, Object> variables = new java.util.HashMap<>();
            for (String name : List.of(
                    "cfg",
                    "method",
                    "chatId",
                    "messageId",
                    "text",
                    "parseMode",
                    "inlineKeyboard",
                    "document",
                    "photo",
                    "fileName",
                    "caption",
                    "callbackQueryId",
                    "bpmnErrorOn")) {
                variables.put(name, null);
            }
            variables.put("method", "sendMessage");
            variables.put("chatId", 42L);
            variables.put("text", "hello");
            engine.getRuntimeService().startProcessInstanceByKey("telegram-call", variables);
        });
        assertThat(api.calls("sendMessage")).hasSize(1);
        assertThat(starter.isAlive()).as("the start is still blocked").isTrue();
        assertThatThrownBy(() -> plugin.startInbound(engine))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already start");

        starter.join(60_000);
        assertThat(starter.isAlive()).isFalse();
        assertThat(startFailure.get()).isNull();
        assertThat(api.calls("setWebhook")).hasSize(1);
    }
}
