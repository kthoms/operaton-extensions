/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import static io.github.kthoms.operaton.connector.telegram.InboundSupport.map;
import static io.github.kthoms.operaton.connector.telegram.InboundSupport.route;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.telegram.TelegramBotConfig.InboundMode;
import io.github.kthoms.operaton.connector.telegram.inbound.InboundRoute;
import io.github.kthoms.operaton.connector.telegram.inbound.InboundRoutes;
import io.github.kthoms.operaton.connector.telegram.inbound.UpdateType;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Everything that must stop the engine at startup instead of surfacing with the first call or update. */
class ConfigurationTest {

    private static TelegramBotConfig bot() {
        TelegramBotConfig bot = new TelegramBotConfig();
        bot.setToken("123456:abc_DEF-ghi");
        return bot;
    }

    private static void invalidBot(Consumer<TelegramBotConfig> change, String message) {
        TelegramBotConfig bot = bot();
        change.accept(bot);
        assertThatThrownBy(() -> bot.validate("ops"))
                .isInstanceOf(TelegramException.class)
                .hasMessage(message);
    }

    @Test
    void aMinimalBotIsValidAndHasDocumentedDefaults() {
        TelegramBotConfig bot = bot();
        bot.validate("ops");

        assertThat(bot.getBaseUrl()).isEqualTo("https://api.telegram.org");
        assertThat(bot.getConnectTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(bot.getRequestTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(bot.getMaxRetries()).isEqualTo(2);
        assertThat(bot.getInboundMode()).isEqualTo(InboundMode.NONE);
        assertThat(bot.getPollTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(bot.getPollLimit()).isEqualTo(100);
        assertThat(bot.getMaxHandlingAttempts()).isEqualTo(3);
        assertThat(bot.getMaxUploadBytes()).isEqualTo(50L * 1024 * 1024);
    }

    @Test
    void invalidBotSettingsAreRefusedWithTheBotNamed() {
        invalidBot(b -> b.setToken(null), "Telegram bot 'ops': token is required");
        invalidBot(b -> b.setToken(" "), "Telegram bot 'ops': token is required");
        invalidBot(
                b -> b.setToken("not a token!"),
                "Telegram bot 'ops': token has an invalid form (expected <id>:<secret> from BotFather)");
        invalidBot(b -> b.setBaseUrl("ftp://x"), "Telegram bot 'ops': base-url must be an http(s) URL with a host");
        invalidBot(b -> b.setBaseUrl("http://"), "Telegram bot 'ops': base-url is not a valid URL");
        invalidBot(
                b -> b.setRequestTimeout(Duration.ZERO),
                "Telegram bot 'ops': request-timeout must be a positive duration");
        invalidBot(b -> b.setMaxRetries(-1), "Telegram bot 'ops': max-retries must not be negative");
        invalidBot(
                b -> b.setMaxCallDuration(null),
                "Telegram bot 'ops': max-call-duration must be at least request-timeout, was null");
        invalidBot(
                b -> {
                    b.setRequestTimeout(Duration.ofSeconds(20));
                    b.setMaxCallDuration(Duration.ofSeconds(19));
                },
                "Telegram bot 'ops': max-call-duration must be at least request-timeout, was PT19S");
        invalidBot(
                b -> {
                    b.setInboundMode(TelegramBotConfig.InboundMode.POLLING);
                    b.setRequestTimeout(Duration.ofSeconds(30));
                    b.setPollTimeout(Duration.ofSeconds(60));
                    b.setMaxCallDuration(Duration.ofSeconds(89));
                },
                "Telegram bot 'ops': max-call-duration must be at least request-timeout + poll-timeout (PT1M30S) when inbound-mode is polling,"
                        + " so that one long poll fits; was PT1M29S");
        invalidBot(
                b -> b.setMaxCallDuration(Duration.ofHours(2)),
                "Telegram bot 'ops': max-call-duration must not exceed PT1H, was PT2H");
        invalidBot(
                b -> b.setDefaultParseMode("bold"),
                "Invalid parse mode 'bold'; use HTML, MarkdownV2 or Markdown (or leave it out for plain text)");
        invalidBot(b -> b.setPollLimit(101), "Telegram bot 'ops': poll-limit must be 1 to 100");
        invalidBot(
                b -> b.setPollTimeout(Duration.ofMillis(1500)),
                "Telegram bot 'ops': poll-timeout must be whole seconds, 0 to 3600");
        invalidBot(b -> b.setMaxHandlingAttempts(0), "Telegram bot 'ops': max-handling-attempts must be at least 1");
        invalidBot(b -> b.setSeenUpdates(0), "Telegram bot 'ops': seen-updates must be at least 1");
        invalidBot(
                b -> b.setWebhookUrl("https://x/y"),
                "Telegram bot 'ops': webhook-url only applies to inbound-mode webhook");
    }

    @Test
    void plainHttpIsOnlyAcceptedForLoopbackOrWithTheExplicitOptIn() {
        String refusal = "Telegram bot 'ops': base-url must be an https URL (http only for a loopback host, or with"
                + " allow-insecure-http), because every request carries the bot token";
        invalidBot(b -> b.setBaseUrl("http://bot-api.internal:8081"), refusal);
        invalidBot(b -> b.setBaseUrl("http://10.0.0.5"), refusal);
        for (String ok : new String[] {
            "https://api.telegram.org", "http://localhost:8081", "http://127.0.0.1:1", "http://[::1]:8081"
        }) {
            TelegramBotConfig bot = bot();
            bot.setBaseUrl(ok);
            bot.validate("ops");
        }
        TelegramBotConfig optedIn = bot();
        optedIn.setBaseUrl("http://bot-api.internal:8081");
        optedIn.setAllowInsecureHttp(true);
        optedIn.validate("ops");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://user:pw@api.telegram.org",
                "https://api.telegram.org/?x=1",
                "https://api.telegram.org/#f"
            })
    void aBaseUrlWithCredentialsAQueryOrAFragmentIsRefused(String url) {
        invalidBot(
                b -> b.setBaseUrl(url),
                "Telegram bot 'ops': base-url must not contain credentials, a query or a fragment");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "has space", "ünicode", "semi;colon"})
    void aWebhookNeedsAWellFormedSecretToken(String secret) {
        invalidBot(
                b -> {
                    b.setInboundMode(InboundMode.WEBHOOK);
                    b.setWebhookSecretToken(secret);
                },
                "Telegram bot 'ops': webhook-secret-token is required in webhook mode (1 to 256 characters of A-Z a-z 0-9 _ -)");
    }

    @Test
    void theRegistryRefusesNoBotsAnUnknownDefaultAndALimitOutsideOneTo4000() {
        assertThatThrownBy(() -> new TelegramBotRegistry(Map.of(), null, 2000))
                .hasMessage(
                        "No Telegram bot configured: define at least one under operaton.extensions.connector.telegram.bots");
        assertThatThrownBy(() -> new TelegramBotRegistry(Map.of("a", bot()), "b", 2000))
                .hasMessage("The default Telegram bot 'b' is not configured; configured: [a]");
        assertThatThrownBy(() -> new TelegramBotRegistry(Map.of("a", bot()), null, 0))
                .hasMessageContaining("string-variable-limit must be between 1 and 4000")
                .hasMessageContaining("not 0");
        assertThatThrownBy(() -> new TelegramBotRegistry(Map.of("a", bot()), null, 4001))
                .hasMessageContaining("not 4001");
        assertThat(new TelegramBotRegistry(Map.of("a", bot()), null, 4000).stringVariableLimit())
                .isEqualTo(4000);
        assertThat(new TelegramBotRegistry(Map.of("a", bot()), null, 1).stringVariableLimit())
                .isEqualTo(1);
    }

    @Test
    void theRegistryResolvesTheDefaultTheOnlyBotAndRefusesAnAmbiguousCall() {
        Map<String, TelegramBotConfig> two = new LinkedHashMap<>();
        two.put("a", bot());
        two.put("b", bot());

        assertThat(new TelegramBotRegistry(Map.of("only", bot()), null, 2000).resolve(null))
                .isEqualTo("only");
        assertThat(new TelegramBotRegistry(two, "b", 2000).resolve(null)).isEqualTo("b");
        assertThat(new TelegramBotRegistry(two, "b", 2000).resolve("a")).isEqualTo("a");
        assertThatThrownBy(() -> new TelegramBotRegistry(two, null, 2000).resolve(null))
                .hasMessage("No 'config' given and no default Telegram bot configured; configured bots: [a, b]");
    }

    @Test
    void aClosedRegistryRefusesCalls() {
        TelegramBotRegistry registry = new TelegramBotRegistry(Map.of("a", bot()), null, 2000);
        registry.close();

        assertThatThrownBy(() -> registry.bot("a")).hasMessage("The Telegram bot registry is closed");
    }

    @Test
    void theRegistryOutsideACommandFailsWithAnExplanation() {
        assertThatThrownBy(TelegramBotRegistry::current)
                .isInstanceOf(TelegramException.class)
                .hasMessageContaining("must run inside a process engine command");
    }

    @Test
    void aPluginGivenAReadyRegistryRefusesADifferentLimit() {
        TelegramBotRegistry registry = new TelegramBotRegistry(Map.of("a", bot()), null, 2000);
        TelegramConnectorPlugin plugin = new TelegramConnectorPlugin(registry);
        plugin.setStringVariableLimit(3000);

        assertThatThrownBy(() -> plugin.preInit(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("string-variable-limit 3000 was set on the plugin")
                .hasMessageContaining("string-variable-limit 2000");
    }

    // --- routes ---------------------------------------------------------------------------------------------------

    private static TelegramBotRegistry pollingBots() {
        TelegramBotConfig bot = bot();
        bot.setInboundMode(InboundMode.POLLING);
        return new TelegramBotRegistry(Map.of("main", bot), null, 2000);
    }

    private static InboundRoute valid() {
        InboundRoute route = route("r", UpdateType.MESSAGE);
        route.setAllowedChatIds(List.of(1L));
        route.setStartProcess("p");
        return route;
    }

    private static void invalidRoute(Consumer<InboundRoute> change, String message) {
        InboundRoute route = valid();
        change.accept(route);
        assertThatThrownBy(() -> InboundRoutes.compile(pollingBots(), List.of(route)))
                .isInstanceOf(TelegramException.class)
                .hasMessage(message);
    }

    @Test
    void aMinimalRouteIsValid() {
        assertThat(InboundRoutes.compile(pollingBots(), List.of(valid()))).isNotNull();
    }

    @Test
    void invalidRoutesAreRefusedWithTheRouteNamed() {
        invalidRoute(r -> r.setId(" "), "A Telegram route needs an id");
        invalidRoute(
                r -> r.setUpdateType(null),
                "Telegram route 'r': update-type is required (message, edited-message, channel-post or callback-query)");
        invalidRoute(
                r -> r.setStartMessage("m"),
                "Telegram route 'r': set exactly one of start-process, start-message and correlate-message");
        invalidRoute(
                r -> r.setStartProcess(null),
                "Telegram route 'r': set exactly one of start-process, start-message and correlate-message");
        invalidRoute(
                r -> r.setAllowedChatIds(List.of()),
                "Telegram route 'r': set allowed-chat-ids or allowed-user-ids, or allow-any-sender=true: anyone who finds the bot can write to it");
        invalidRoute(
                r -> r.setAllowAnySender(true),
                "Telegram route 'r': allow-any-sender=true contradicts an allow list; set only one");
        invalidRoute(
                r -> r.setTextPattern("(unclosed"),
                "Telegram route 'r': the pattern is not a valid regular expression: Unclosed group");
        invalidRoute(
                r -> r.setDataPattern("x"), "Telegram route 'r': data-pattern only applies to callback-query routes");
        invalidRoute(
                r -> r.setAnswerText("x"),
                "Telegram route 'r': answer-callback, answer-text and unmatched-answer-text only apply to callback-query routes");
        invalidRoute(
                r -> r.setCorrelationKeys(map("k", "chatId")),
                "Telegram route 'r': correlation-keys only apply to correlate-message routes");
        invalidRoute(
                r -> r.setVariables(map("v", "nonsense")),
                "Telegram route 'r': Unknown value reference 'nonsense'; use chatId, userId, messageId, updateId, username,"
                        + " firstName, text, data, callbackQueryId or group:<name>");
        invalidRoute(
                r -> r.setVariables(map("v", "data")),
                "Telegram route 'r': 'data' is not available in message updates");
        invalidRoute(
                r -> r.setVariables(map("v", "group:missing")),
                "Telegram route 'r': 'group:missing' names a group the route's text-pattern does not define; defined: []");
        invalidRoute(r -> r.setVariables(map(" ", "chatId")), "Telegram route 'r': a process variable name is blank");
    }

    @Test
    void invalidCallbackRoutesAreRefused() {
        InboundRoute noKeys = route("cb", UpdateType.CALLBACK_QUERY);
        noKeys.setAllowAnySender(true);
        noKeys.setCorrelateMessage("m");
        assertThatThrownBy(() -> InboundRoutes.compile(pollingBots(), List.of(noKeys)))
                .hasMessage(
                        "Telegram route 'cb': correlate-message needs a business-key or correlation-keys to find the"
                                + " waiting instance");

        InboundRoute textOnCallback = route("cb", UpdateType.CALLBACK_QUERY);
        textOnCallback.setAllowAnySender(true);
        textOnCallback.setStartProcess("p");
        textOnCallback.setVariables(map("v", "text"));
        assertThatThrownBy(() -> InboundRoutes.compile(pollingBots(), List.of(textOnCallback)))
                .hasMessage("Telegram route 'cb': 'text' is not available in callback_query updates");

        InboundRoute unmatchedOnStart = route("cb", UpdateType.CALLBACK_QUERY);
        unmatchedOnStart.setAllowAnySender(true);
        unmatchedOnStart.setStartProcess("p");
        unmatchedOnStart.setUnmatchedAnswerText("gone");
        assertThatThrownBy(() -> InboundRoutes.compile(pollingBots(), List.of(unmatchedOnStart)))
                .hasMessage("Telegram route 'cb': unmatched-answer-text only applies to correlate-message routes");

        InboundRoute tooLong = route("cb", UpdateType.CALLBACK_QUERY);
        tooLong.setAllowAnySender(true);
        tooLong.setStartProcess("p");
        tooLong.setAnswerText("x".repeat(201));
        assertThatThrownBy(() -> InboundRoutes.compile(pollingBots(), List.of(tooLong)))
                .hasMessageContaining("at most 200 characters");
    }

    @Test
    void routesAndBotsMustAgreeAboutInbound() {
        InboundRoute a = valid();
        InboundRoute b = valid();

        assertThatThrownBy(() -> InboundRoutes.compile(pollingBots(), List.of(a, b)))
                .hasMessage("Telegram route 'r' is defined twice");
        assertThatThrownBy(() -> InboundRoutes.compile(
                        new TelegramBotRegistry(Map.of("main", bot()), null, 2000), List.of(valid())))
                .hasMessage("Telegram route 'r' belongs to bot 'main', which has inbound-mode none: set inbound-mode to"
                        + " polling or webhook");
        assertThatThrownBy(() -> InboundRoutes.compile(pollingBots(), List.of()))
                .hasMessage("Telegram bot 'main' has inbound-mode polling but no route handles its updates");
        InboundRoute wrongBot = valid();
        wrongBot.setBot("nobody");
        assertThatThrownBy(() -> InboundRoutes.compile(pollingBots(), List.of(wrongBot)))
                .hasMessage("Unknown Telegram bot configuration 'nobody'; configured: [main]");
    }

    @Test
    void aPluginWithInvalidRoutesStopsTheEngineBuild() {
        TelegramConnectorPlugin plugin = Engines.plugin(Map.of("main", bot()), List.of(valid()));

        assertThatThrownBy(() -> Engines.build(plugin))
                .hasMessageContaining("Telegram route 'r' belongs to bot 'main', which has inbound-mode none");
    }

    @Test
    void copyCarriesEveryInstanceField() throws IllegalAccessException {
        TelegramBotConfig original = new TelegramBotConfig();
        TelegramBotConfig defaults = new TelegramBotConfig();
        int fields = 0;
        for (Field field : TelegramBotConfig.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            Object changed = nonDefault(field.getType());
            assertThat(changed).as(field.getName()).isNotEqualTo(field.get(defaults));
            field.set(original, changed);
            fields++;
        }

        TelegramBotConfig copy = original.copy();

        assertThat(fields).isEqualTo(21);
        assertThat(copy).isNotSameAs(original);
        for (Field field : TelegramBotConfig.class.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                field.setAccessible(true);
                assertThat(field.get(copy)).as(field.getName()).isEqualTo(field.get(original));
            }
        }
    }

    private static Object nonDefault(Class<?> type) {
        if (type == String.class) {
            return "https://example.test/changed";
        }
        if (type == Duration.class) {
            return Duration.ofMillis(4321);
        }
        if (type == int.class) {
            return 7;
        }
        if (type == long.class) {
            return 7L;
        }
        if (type == boolean.class) {
            return true;
        }
        if (type == InboundMode.class) {
            return InboundMode.WEBHOOK;
        }
        throw new IllegalStateException("not implemented: a non-default value for a field of type " + type);
    }

    @Test
    void theRegistryKeepsAValidatedSnapshotThatLaterChangesOfTheCallersObjectDoNotReach() {
        TelegramBotConfig bot = bot();
        TelegramBotRegistry registry = new TelegramBotRegistry(Map.of("a", bot), null, 2000);

        bot.setBaseUrl("http://attacker.example.test");
        bot.setToken("999:other");
        registry.config("a").setToken("888:through-the-getter");

        assertThat(registry.config("a").getBaseUrl()).isEqualTo(TelegramBotConfig.DEFAULT_BASE_URL);
        assertThat(registry.config("a").getToken()).isEqualTo("123456:abc_DEF-ghi");
        assertThat(registry.bot("a").config().getToken()).isEqualTo("123456:abc_DEF-ghi");
    }
}
