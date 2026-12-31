/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.rss.RssPlugin;
import io.github.kthoms.operaton.connector.rss.delegate.RssDelegate;
import io.github.kthoms.operaton.connector.rss.feed.FeedService;
import io.github.kthoms.operaton.connector.rss.feed.Settings;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Property binding of every property, the switch and the conditional beans (TEST-11); no engine is needed. */
class RssAutoConfigurationTest {

    private static final String PREFIX = RssProperties.PREFIX + ".";

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(RssAutoConfiguration.class));

    @Test
    void theDefaultsAreAppliedWithoutAnyProperty() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(RssPlugin.class).hasBean("rssPlugin");
            assertThat(context.getBean("rss")).isInstanceOf(RssDelegate.class);
            assertThat(context.getBean(FeedService.class).settings()).isEqualTo(Settings.defaults());
            assertThat(context.getBean(RssProperties.class).isEnabled()).isTrue();
        });
    }

    @Test
    void everyPropertyIsBoundOntoTheSettings() {
        runner.withPropertyValues(
                        PREFIX + "max-feed-size=2MB",
                        PREFIX + "max-entries=12",
                        PREFIX + "connect-timeout=3s",
                        PREFIX + "request-timeout=45s",
                        PREFIX + "allowed-hosts=feeds.example.com,*.regulator.example.org:8443",
                        PREFIX + "allow-insecure-http=true",
                        PREFIX + "string-variable-limit=4000")
                .run(context -> assertThat(context.getBean(FeedService.class).settings())
                        .isEqualTo(new Settings(
                                2L * 1024 * 1024,
                                12,
                                Duration.ofSeconds(3),
                                Duration.ofSeconds(45),
                                List.of("feeds.example.com", "*.regulator.example.org:8443"),
                                true,
                                4000)));
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(RssPlugin.class);
            assertThat(context).doesNotHaveBean("rss");
        });
        runner.withPropertyValues(PREFIX + "enabled=true")
                .run(context -> assertThat(context).hasSingleBean(RssPlugin.class));
    }

    @Test
    void invalidValuesStopTheStartupNamingTheSetting() {
        runner.withPropertyValues(PREFIX + "enabled=maybe")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining(PREFIX + "enabled"));
        runner.withPropertyValues(PREFIX + "max-entries=0")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("maxEntries"));
        runner.withPropertyValues(PREFIX + "max-feed-size=257MB")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("maxFeedBytes"));
        runner.withPropertyValues(PREFIX + "allowed-hosts=https://feeds.example.com")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("allowedHosts"));
        runner.withPropertyValues(PREFIX + "string-variable-limit=4001")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("string-variable-limit"));
    }

    @Test
    void beansOfTheApplicationAreKept() {
        runner.withUserConfiguration(UserPluginConfiguration.class).run(context -> {
            assertThat(context).hasSingleBean(RssPlugin.class);
            assertThat(context.getBean(RssPlugin.class)).isSameAs(UserPluginConfiguration.PLUGIN);
        });
        runner.withBean("rss", String.class, () -> "mine")
                .run(context -> assertThat(context.getBean("rss")).isEqualTo("mine"));
    }

    @Test
    void closingTheContextClosesThePluginAndItsService() {
        FeedService[] service = new FeedService[1];
        RssPlugin[] plugin = new RssPlugin[1];
        runner.run(context -> {
            service[0] = context.getBean(FeedService.class);
            plugin[0] = context.getBean(RssPlugin.class);
            assertThat(service[0].isClosed()).isFalse();
        });
        assertThat(service[0].isClosed()).isTrue();
        org.assertj.core.api.Assertions.assertThatThrownBy(plugin[0]::getService)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The RSS connector plugin is closed");
    }

    @Configuration(proxyBeanMethods = false)
    static class UserPluginConfiguration {

        static final RssPlugin PLUGIN = new RssPlugin();

        @Bean
        RssPlugin rssPlugin() {
            return PLUGIN;
        }
    }
}
