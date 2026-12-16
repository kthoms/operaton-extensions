/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.chat.ChatChannelRegistry;
import io.github.kthoms.operaton.connector.chat.ChatConnectorPlugin;
import io.github.kthoms.operaton.connector.chat.ChatProvider;
import io.github.kthoms.operaton.connector.chat.delegate.ChatSendDelegate;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class ChatConnectorAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ChatConnectorAutoConfiguration.class));

    @Test
    void bindsChannelsAndRegistersPluginAndDelegate() {
        runner.withPropertyValues(
                        "operaton.extensions.connector.chat.default-config=ops-slack",
                        "operaton.extensions.connector.chat.channels.ops-slack.provider=slack-api",
                        "operaton.extensions.connector.chat.channels.ops-slack.token=xoxb-1",
                        "operaton.extensions.connector.chat.channels.ops-slack.default-channel=C1",
                        "operaton.extensions.connector.chat.channels.ops-slack.max-retries=5",
                        "operaton.extensions.connector.chat.channels.ops-slack.request-timeout=PT7S",
                        "operaton.extensions.connector.chat.channels.ops-slack.max-call-duration=PT45S",
                        "operaton.extensions.connector.chat.channels.mm.provider=mattermost-api",
                        "operaton.extensions.connector.chat.channels.mm.base-url=http://localhost:8065",
                        "operaton.extensions.connector.chat.channels.mm.token=t",
                        "operaton.extensions.connector.chat.channels.mm.team=demo")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ChatConnectorPlugin.class).hasSingleBean(ChatSendDelegate.class);
                    ChatChannelRegistry registry = context.getBean(ChatChannelRegistry.class);
                    assertThat(registry.channel(null).name()).isEqualTo("ops-slack");
                    assertThat(registry.channel("mm").provider()).isEqualTo(ChatProvider.MATTERMOST_API);
                    assertThat(context.getBean(ChatConnectorProperties.class)
                                    .getChannels()
                                    .get("ops-slack")
                                    .getRequestTimeout())
                            .isEqualTo(Duration.ofSeconds(7));
                    assertThat(context.getBean(ChatConnectorProperties.class)
                                    .getChannels()
                                    .get("ops-slack")
                                    .getMaxCallDuration())
                            .isEqualTo(Duration.ofSeconds(45));
                });
    }

    @Test
    void refusesToStartWithoutChannels() {
        runner.run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("No chat channel configured"));
    }

    @Test
    void refusesToStartWithInvalidChannel() {
        runner.withPropertyValues("operaton.extensions.connector.chat.channels.a.provider=slack-api")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("token is required for provider slack-api"));
    }

    private static final String GENERIC = "operaton.extensions.connector.chat.channels.relay.";

    @Test
    void theStringVariableLimitDefaultsTo2000AndCanBeRaisedTo4000() {
        runner.withPropertyValues(
                        GENERIC + "provider=generic-webhook", GENERIC + "webhook-url=https://relay.example/messages")
                .run(context -> assertThat(
                                context.getBean(ChatChannelRegistry.class).stringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(
                        GENERIC + "provider=generic-webhook",
                        GENERIC + "webhook-url=https://relay.example/messages",
                        "operaton.extensions.connector.chat.string-variable-limit=4000")
                .run(context -> assertThat(context.getBean(ChatChannelRegistry.class)
                                .channel("relay")
                                .stringVariableLimit())
                        .isEqualTo(4000));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 4001})
    void refusesToStartWithAStringVariableLimitOutsideOneTo4000(int limit) {
        runner.withPropertyValues(
                        GENERIC + "provider=generic-webhook",
                        GENERIC + "webhook-url=https://relay.example/messages",
                        "operaton.extensions.connector.chat.string-variable-limit=" + limit)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + limit));
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues("operaton.extensions.connector.chat.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(ChatConnectorPlugin.class));
    }
}
