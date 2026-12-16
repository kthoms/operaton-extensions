/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class ChatChannelConfigTest {

    private static ChatChannelConfig config(String provider, Consumer<ChatChannelConfig> customise) {
        ChatChannelConfig config = new ChatChannelConfig();
        config.setProvider(provider);
        customise.accept(config);
        return config;
    }

    private static void assertInvalid(ChatChannelConfig config, String... messageParts) {
        assertThatThrownBy(() -> config.validate("ops"))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("Chat channel 'ops'")
                .satisfies(e -> {
                    for (String part : messageParts) {
                        assertThat(e.getMessage()).contains(part);
                    }
                });
    }

    @Test
    void validConfigurationsOfEveryProviderPass() {
        config("slack-webhook", c -> c.setWebhookUrl("https://hooks.slack.com/services/T/B/x"))
                .validate("a");
        config("slack-api", c -> c.setToken("xoxb-1")).validate("a");
        config("slack-api", c -> {
                    c.setToken("xoxb-1");
                    c.setBaseUrl("http://localhost:8080/");
                })
                .validate("a");
        config("teams-webhook", c -> c.setWebhookUrl("https://x.webhook.office.com/webhookb2/abc"))
                .validate("a");
        config("mattermost-webhook", c -> c.setWebhookUrl("https://mm:8065/hooks/abc"))
                .validate("a");
        config("mattermost-api", c -> {
                    c.setBaseUrl("http://mm:8065");
                    c.setAllowInsecureHttp(true);
                    c.setToken("t");
                    c.setTeam("demo");
                })
                .validate("a");
        config("generic-webhook", c -> {
                    c.setWebhookUrl("https://relay.example/in");
                    c.setToken("t");
                    c.setHeaders(Map.of("X-Key", "v"));
                })
                .validate("a");
    }

    @Test
    void providerIsRequiredAndMustBeKnown() {
        assertInvalid(new ChatChannelConfig(), "provider is required", "slack-api");
        assertInvalid(config("discord", c -> {}), "Unknown chat provider 'discord'", "mattermost-api");
        assertThat(ChatProvider.byId("Slack_API")).isEqualTo(ChatProvider.SLACK_API);
    }

    @Test
    void webhookProvidersNeedAValidWebhookUrl() {
        assertInvalid(config("slack-webhook", c -> {}), "webhook-url is required for provider slack-webhook");
        ChatChannelConfig bad = config("teams-webhook", c -> c.setWebhookUrl("ftp://secret-host/hook?key=abc123"));
        assertInvalid(bad, "webhook-url is not a valid absolute http or https URL");
        assertThatThrownBy(() -> bad.validate("ops")).hasMessageNotContaining("abc123");
        assertInvalid(config("teams-webhook", c -> c.setWebhookUrl("not a url")), "webhook-url is not a valid");
    }

    @Test
    void apiProvidersNeedATokenAndMattermostABaseUrl() {
        assertInvalid(config("slack-api", c -> {}), "token is required for provider slack-api");
        assertInvalid(
                config("mattermost-api", c -> c.setToken("t")), "base-url is required for provider mattermost-api");
        assertInvalid(
                config("mattermost-api", c -> {
                    c.setToken("t");
                    c.setBaseUrl("mm.example");
                }),
                "base-url is not a valid");
    }

    @Test
    void settingsThatTheProviderDoesNotUseAreRefused() {
        assertInvalid(
                config("slack-webhook", c -> {
                    c.setWebhookUrl("https://h/x");
                    c.setToken("t");
                }),
                "token is not used by provider slack-webhook");
        assertInvalid(
                config("slack-api", c -> {
                    c.setToken("t");
                    c.setWebhookUrl("https://h/x");
                }),
                "webhook-url is not used by provider slack-api");
        assertInvalid(
                config("slack-api", c -> {
                    c.setToken("t");
                    c.setTeam("demo");
                }),
                "team is not used by provider slack-api");
        assertInvalid(
                config("teams-webhook", c -> {
                    c.setWebhookUrl("https://h/x");
                    c.setDefaultChannel("General");
                }),
                "default-channel is not used by provider teams-webhook");
        assertInvalid(
                config("teams-webhook", c -> {
                    c.setWebhookUrl("https://h/x");
                    c.setUsername("bot");
                }),
                "username is not used by provider teams-webhook");
        assertInvalid(
                config("slack-api", c -> {
                    c.setToken("t");
                    c.setHeaders(Map.of("X", "y"));
                }),
                "headers apply to generic-webhook only");
    }

    @Test
    void iconEmojiAndIconUrlExcludeEachOther() {
        assertInvalid(
                config("slack-api", c -> {
                    c.setToken("t");
                    c.setIconEmoji(":bell:");
                    c.setIconUrl("https://x/i.png");
                }),
                "mutually exclusive");
    }

    @Test
    void timeoutsAndRetriesAreChecked() {
        ChatChannelConfig base = config("slack-api", c -> c.setToken("t"));
        base.setConnectTimeout(Duration.ZERO);
        assertInvalid(base, "connect-timeout must be a positive duration");
        ChatChannelConfig request = config("slack-api", c -> c.setToken("t"));
        request.setRequestTimeout(Duration.ofSeconds(-1));
        assertInvalid(request, "request-timeout must be a positive duration");
        ChatChannelConfig retries = config("slack-api", c -> c.setToken("t"));
        retries.setMaxRetries(11);
        assertInvalid(retries, "max-retries must be between 0 and 10");
        ChatChannelConfig wait = config("slack-api", c -> c.setToken("t"));
        wait.setMaxRetryWait(Duration.ofSeconds(-1));
        assertInvalid(wait, "max-retry-wait must not be negative");
        ChatChannelConfig delay = config("slack-api", c -> c.setToken("t"));
        delay.setRetryDelay(null);
        assertInvalid(delay, "retry-delay must not be negative");
    }

    @Test
    void maxCallDurationIsBoundedByTheRequestTimeoutAndOneHour() {
        ChatChannelConfig missing = config("slack-api", c -> c.setToken("t"));
        missing.setMaxCallDuration(null);
        assertInvalid(missing, "max-call-duration must be at least request-timeout");
        ChatChannelConfig below = config("slack-api", c -> c.setToken("t"));
        below.setRequestTimeout(Duration.ofSeconds(20));
        below.setMaxCallDuration(Duration.ofSeconds(19));
        assertInvalid(below, "max-call-duration must be at least request-timeout");
        ChatChannelConfig above = config("slack-api", c -> c.setToken("t"));
        above.setMaxCallDuration(Duration.ofHours(2));
        assertInvalid(above, "max-call-duration must not exceed PT1H");
        ChatChannelConfig lower = config("slack-api", c -> c.setToken("t"));
        lower.setRequestTimeout(Duration.ofSeconds(20));
        lower.setMaxCallDuration(Duration.ofSeconds(20));
        lower.validate("ops");
        ChatChannelConfig upper = config("slack-api", c -> c.setToken("t"));
        upper.setMaxCallDuration(Duration.ofHours(1));
        upper.validate("ops");
        assertThat(new ChatChannelConfig().getMaxCallDuration()).isEqualTo(Duration.ofMinutes(4));
    }

    @Test
    void blankValuesCountAsUnsetAndBaseUrlLosesItsTrailingSlash() {
        ChatChannelConfig config = config("slack-api", c -> {
            c.setToken(" t ");
            c.setBaseUrl("http://localhost:1/");
            c.setDefaultChannel("  ");
            c.setUsername("");
        });

        assertThat(config.getToken()).isEqualTo("t");
        assertThat(config.getBaseUrl()).isEqualTo("http://localhost:1");
        assertThat(config.getDefaultChannel()).isNull();
        assertThat(config.getUsername()).isNull();
    }

    @Test
    void registryValidatesAllChannelsAndTheDefault() {
        ChatChannelConfig good = config("slack-api", c -> c.setToken("t"));
        ChatChannelConfig bad = config("slack-api", c -> {});

        assertThatThrownBy(() -> new ChatChannelRegistry(Map.of(), null))
                .hasMessageContaining("No chat channel configured");
        assertThatThrownBy(() -> new ChatChannelRegistry(Map.of("bad", bad), null))
                .hasMessageContaining("Chat channel 'bad'");
        assertThatThrownBy(() -> new ChatChannelRegistry(Map.of("good", good), "other"))
                .hasMessageContaining("default chat channel 'other' is not configured");
    }

    @Test
    void registryResolvesDefaultAndNamedChannels() {
        ChatChannelConfig slack = config("slack-api", c -> c.setToken("t"));
        ChatChannelConfig teams = config("teams-webhook", c -> c.setWebhookUrl("https://h/x"));

        ChatChannelRegistry single = new ChatChannelRegistry(Map.of("slack", slack), null);
        assertThat(single.channel(null).name()).isEqualTo("slack");
        assertThat(single.channel("slack")).isSameAs(single.channel("slack"));

        ChatChannelRegistry two =
                new ChatChannelRegistry(new LinkedHashMap<>(Map.of("slack", slack, "teams", teams)), "teams");
        assertThat(two.channel("").provider()).isEqualTo(ChatProvider.TEAMS_WEBHOOK);
        assertThat(two.names()).containsExactlyInAnyOrder("slack", "teams");
        assertThatThrownBy(() -> two.channel("nope"))
                .hasMessageContaining("Unknown chat channel configuration 'nope'")
                .hasMessageContaining("slack");

        ChatChannelRegistry noDefault =
                new ChatChannelRegistry(new LinkedHashMap<>(Map.of("slack", slack, "teams", teams)), null);
        assertThatThrownBy(() -> noDefault.channel(null)).hasMessageContaining("No 'config' given");

        two.close();
        assertThatThrownBy(() -> two.channel("slack")).hasMessageContaining("closed");
    }
}
