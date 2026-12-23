/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.inbound;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.connector.whatsappbusiness.WhatsappBusinessConfig;
import io.github.kthoms.operaton.connector.whatsappbusiness.inbound.WhatsappWebhookHandler.Response;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;
import org.slf4j.LoggerFactory;

/** {@code receive} never throws: a parser that fails in any way is a 400, logged without the delivery's content. */
class WebhookParseFailureTest {

    private static final String SECRET = "test-app-secret-0000"; // throwaway test value

    private ProcessEngine engine;

    @AfterEach
    void close() {
        if (engine != null) {
            engine.close();
        }
    }

    private static String sign(byte[] body) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
    }

    private WhatsappWebhookHandler handler(WhatsappWebhookHandler.EventParser parser) {
        WhatsappBusinessConfig config = new WhatsappBusinessConfig();
        config.setAccessToken("test-access-token-0000");
        config.setPhoneNumberId("106540352242922");
        config.setAppSecret(SECRET);
        config.setWebhookVerifyToken("test-verify-token-0000");
        ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("whatsapp-parse-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=1000");
        configuration.setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(new SpinProcessEnginePlugin());
        engine = configuration.buildProcessEngine();
        return new WhatsappWebhookHandler(config, engine, parser);
    }

    @Test
    void anyRuntimeExceptionOfTheParserIsAnswered400AndLoggedAtWarnWithoutContent() throws Exception {
        RuntimeException[] failures = {
            new IllegalStateException("content-of-the-delivery"),
            new ClassCastException("content-of-the-delivery"),
            new NullPointerException("content-of-the-delivery"),
            new IndexOutOfBoundsException("content-of-the-delivery"),
        };
        Logger logger = (Logger) LoggerFactory.getLogger(WhatsappWebhookHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            byte[] body = "{\"object\":\"whatsapp_business_account\",\"entry\":[]}".getBytes(StandardCharsets.UTF_8);
            for (RuntimeException failure : failures) {
                WhatsappWebhookHandler handler = handler((delivery, phoneNumberId) -> {
                    throw failure;
                });

                Response response = handler.receive(sign(body), body);

                assertThat(response)
                        .as(failure.getClass().getSimpleName())
                        .isEqualTo(new Response(400, "the body is not a WhatsApp Business notification"));
                engine.close();
                engine = null;
            }
            assertThat(appender.list)
                    .filteredOn(e -> e.getLevel() == Level.WARN)
                    .hasSize(failures.length)
                    .allSatisfy(e -> assertThat(e.getFormattedMessage())
                            .contains("could not be parsed")
                            .doesNotContain("content-of-the-delivery"));
            assertThat(appender.list)
                    .filteredOn(e -> e.getLevel() == Level.ERROR)
                    .isEmpty();
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void aParserFailureAnswers400EveryTimeAndTheSignatureCheckStillComesFirst() throws Exception {
        byte[] body = "{\"object\":\"whatsapp_business_account\",\"entry\":[]}".getBytes(StandardCharsets.UTF_8);
        WhatsappWebhookHandler handler = handler((delivery, phoneNumberId) -> {
            throw new IllegalStateException("boom");
        });

        assertThat(handler.receive(sign(body), body).status()).isEqualTo(400);
        assertThat(handler.receive(sign(body), body).status()).isEqualTo(400);
        assertThat(handler.receive("sha256=" + "0".repeat(64), body).status()).isEqualTo(401);
    }
}
