/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.sun.net.httpserver.HttpServer;
import io.github.kthoms.operaton.connector.telegram.TelegramBotConfig;
import io.github.kthoms.operaton.connector.telegram.TelegramConnectorPlugin;
import io.github.kthoms.operaton.connector.telegram.inbound.InboundRoute;
import io.github.kthoms.operaton.connector.telegram.inbound.UpdateType;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/**
 * A stop (Spring's shutdown) must reach a start that is still running: the lifecycle holds no lock of its own. The
 * start blocks while a Bot API server (a real HTTP server) holds the webhook registration.
 */
class TelegramInboundLifecycleTest {

    @Test
    void stopReachesAStartThatIsStillRegisteringAWebhook() throws Exception {
        CountDownLatch registering = new CountDownLatch(1);
        CountDownLatch answer = new CountDownLatch(1);
        HttpServer api = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        api.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            if (exchange.getRequestURI().getPath().endsWith("/setWebhook")) {
                registering.countDown();
                try {
                    answer.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] body = "{\"ok\":true,\"result\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        api.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "fake-bot-api");
            t.setDaemon(true);
            return t;
        }));
        api.start();
        TelegramBotConfig bot = new TelegramBotConfig();
        bot.setToken("222:hook-token");
        bot.setBaseUrl("http://127.0.0.1:" + api.getAddress().getPort());
        bot.setRequestTimeout(Duration.ofSeconds(20));
        bot.setInboundMode(TelegramBotConfig.InboundMode.WEBHOOK);
        bot.setWebhookSecretToken("s3cret_token-1");
        bot.setWebhookUrl("https://bots.example/telegram/webhook/hook");
        InboundRoute route = new InboundRoute();
        route.setId("r");
        route.setUpdateType(UpdateType.MESSAGE);
        route.setTextPattern("/x");
        route.setAllowedChatIds(List.of(42L));
        route.setStartProcess("start");
        TelegramConnectorPlugin plugin = new TelegramConnectorPlugin();
        plugin.setBots(Map.of("hook", bot));
        plugin.setRoutes(List.of(route));
        plugin.setAutoStartInbound(false);
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setJdbcUrl("jdbc:h2:mem:tg-lifecycle-" + System.nanoTime() + ";DB_CLOSE_DELAY=1000");
        configuration.setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(plugin);
        ProcessEngine engine = configuration.buildProcessEngine();
        TelegramInboundLifecycle lifecycle = new TelegramInboundLifecycle(plugin, engine);
        AtomicReference<Throwable> startFailure = new AtomicReference<>();
        Thread starter = new Thread(
                () -> {
                    try {
                        lifecycle.start();
                    } catch (RuntimeException e) {
                        startFailure.set(e);
                    }
                },
                "test-starter");
        starter.setDaemon(true);
        try {
            starter.start();
            assertThat(registering.await(30, TimeUnit.SECONDS)).isTrue();
            assertThat(starter.isAlive()).as("the start is blocked").isTrue();

            assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
                assertThat(lifecycle.isRunning()).isFalse();
                lifecycle.stop();
            });
            assertThat(plugin.webhookHandler("hook")).isEmpty();

            answer.countDown();
            starter.join(60_000);
            assertThat(starter.isAlive()).isFalse();
            assertThat(startFailure.get())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("stopped while");
            assertThat(lifecycle.isRunning()).isFalse();
        } finally {
            answer.countDown();
            plugin.close();
            engine.close();
            api.stop(0);
        }
    }
}
