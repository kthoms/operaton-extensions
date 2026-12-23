/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.mail.Message;
import jakarta.mail.internet.InternetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.cibseven.community.mail.config.MailConfiguration;
import org.cibseven.community.mail.notification.MailNotificationService;
import org.cibseven.community.mail.service.MailService;
import org.cibseven.community.mail.spring.boot.MailConnectorConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The released CIB seven mail Spring Boot starter (cibseven-mail-spring-boot-starter): its auto-configuration binds the
 * {@code camunda.bpm.plugin.mail.*} properties, provides the mail configuration, the mail service and the notification
 * service, and the mail it sends reaches the mail server (Mailpit). The starter loads no engine class, so it runs on
 * Operaton as it is.
 */
@Testcontainers
class MailStarterVerificationTest {

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();

    @Container
    static final GenericContainer<?> MAILPIT = new GenericContainer<>("axllent/mailpit:v1.21")
            .withExposedPorts(1025, 1110, 8025)
            .withEnv("MP_POP3_AUTH", "ada:secret")
            .waitingFor(Wait.forHttp("/readyz").forPort(8025).withStartupTimeout(Duration.ofSeconds(60)));

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        ConfigurationPropertiesAutoConfiguration.class, MailConnectorConfiguration.class))
                .withPropertyValues(
                        "camunda.bpm.plugin.mail.smtp.host=" + MAILPIT.getHost(),
                        "camunda.bpm.plugin.mail.smtp.port=" + MAILPIT.getMappedPort(1025),
                        "camunda.bpm.plugin.mail.sender=shop@example.org",
                        "camunda.bpm.plugin.mail.poll.folder=INBOX",
                        "camunda.bpm.plugin.mail.store.protocol=pop3",
                        "camunda.bpm.plugin.mail.pop3.host=" + MAILPIT.getHost(),
                        "camunda.bpm.plugin.mail.pop3.port=" + MAILPIT.getMappedPort(1110),
                        "camunda.bpm.plugin.mail.user=ada",
                        "camunda.bpm.plugin.mail.password=secret");
    }

    @Test
    void starterBindsTheConfigurationAndSendsMail() {
        runner().withPropertyValues("camunda.bpm.plugin.mail.notification.enabled=false")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(MailConfiguration.class).getSender())
                            .isEqualTo("shop@example.org");
                    assertThat(context).doesNotHaveBean(MailNotificationService.class);

                    MailService mailService = context.getBean(MailService.class);
                    Message message = mailService.createMessage();
                    message.setFrom(new InternetAddress("shop@example.org"));
                    message.setRecipient(Message.RecipientType.TO, new InternetAddress("ada@example.org"));
                    message.setSubject("starter-" + MAILPIT.getMappedPort(1025));
                    message.setText("sent through the starter");
                    mailService.sendMessage(message);

                    await().atMost(Duration.ofSeconds(10))
                            .untilAsserted(
                                    () -> assertThat(subjects()).contains("starter-" + MAILPIT.getMappedPort(1025)));
                });
    }

    @Test
    void notificationServiceIsRegisteredAndRunningWhenEnabled() {
        runner().withPropertyValues("camunda.bpm.plugin.mail.notification.enabled=true")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    MailNotificationService service = context.getBean(MailNotificationService.class);
                    await().atMost(Duration.ofSeconds(10))
                            .untilAsserted(() -> assertThat(service.isRunning()).isTrue());
                });
    }

    private static java.util.List<String> subjects() throws Exception {
        HttpResponse<String> response = HTTP.send(
                HttpRequest.newBuilder(URI.create(
                                "http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025) + "/api/v1/messages"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = JSON.readTree(response.body());
        java.util.List<String> subjects = new java.util.ArrayList<>();
        body.get("messages").forEach(m -> subjects.add(m.get("Subject").asText()));
        return subjects;
    }
}
