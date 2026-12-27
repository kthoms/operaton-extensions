/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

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
import java.util.Map;
import java.util.UUID;
import org.camunda.bpm.extension.mail.config.MailConfiguration;
import org.camunda.bpm.extension.mail.notification.MailNotificationService;
import org.camunda.bpm.extension.mail.service.MailService;
import org.camunda.bpm.extension.mail.spring.boot.MailConnectorConfiguration;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The released Camunda 7 mail Spring Boot starter (camunda-bpm-mail-spring-boot-starter): its auto-configuration binds
 * the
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
                    // the exact bean class of the released starter, not a stand-in
                    assertThat(service.getClass().getName())
                            .isEqualTo("org.camunda.bpm.extension.mail.spring.boot.MailConnectorConfiguration"
                                    + "$SpringBootMailNotificationService");
                    await().atMost(Duration.ofSeconds(10))
                            .untilAsserted(() -> assertThat(service.isRunning()).isTrue());
                });
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class App {}

    /**
     * Operaton's starter, the bridge starter and the mail starter in one Spring Boot 4 application: the mail-send
     * connector of a deployed process is configured only through {@code camunda.bpm.plugin.mail.*}, and its mail
     * arrives at the mail server.
     */
    @Test
    void mailConnectorConfiguredOnlyByTheStarterProperties() throws Exception {
        String subject = "app-" + UUID.randomUUID();
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(App.class)
                .web(WebApplicationType.NONE)
                .properties(
                        "spring.datasource.url=jdbc:h2:mem:mail-starter-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1",
                        "operaton.bpm.database.schema-update=true",
                        "operaton.bpm.job-execution.enabled=false",
                        "camunda.bpm.plugin.mail.notification.enabled=false",
                        "camunda.bpm.plugin.mail.smtp.host=" + MAILPIT.getHost(),
                        "camunda.bpm.plugin.mail.smtp.port=" + MAILPIT.getMappedPort(1025),
                        "camunda.bpm.plugin.mail.sender=shop@example.org")
                .run()) {
            // the starter is active in the Boot 4 application: found through its AutoConfiguration.imports
            assertThat(context.getBean(MailConnectorConfiguration.class)).isNotNull();
            ProcessEngine engine = context.getBean(ProcessEngine.class);
            engine.getRepositoryService()
                    .createDeployment()
                    .addString("starter-send.bpmn", """
                            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                                         xmlns:operaton="http://operaton.org/schema/1.0/bpmn"
                                         targetNamespace="http://operaton.org/extensions/camunda-bridge/mail">
                              <process id="starterSend" isExecutable="true" operaton:historyTimeToLive="1">
                                <startEvent id="start"/>
                                <sequenceFlow id="f1" sourceRef="start" targetRef="sendTask"/>
                                <serviceTask id="sendTask">
                                  <extensionElements>
                                    <operaton:connector>
                                      <operaton:inputOutput>
                                        <operaton:inputParameter name="from">shop@example.org</operaton:inputParameter>
                                        <operaton:inputParameter name="to">ada@example.org</operaton:inputParameter>
                                        <operaton:inputParameter name="subject">${subject}</operaton:inputParameter>
                                        <operaton:inputParameter name="text">sent by a process</operaton:inputParameter>
                                      </operaton:inputOutput>
                                      <operaton:connectorId>mail-send</operaton:connectorId>
                                    </operaton:connector>
                                  </extensionElements>
                                </serviceTask>
                                <sequenceFlow id="f2" sourceRef="sendTask" targetRef="end"/>
                                <endEvent id="end"/>
                              </process>
                            </definitions>
                            """)
                    .deploy();

            engine.getRuntimeService().startProcessInstanceByKey("starterSend", Map.of("subject", subject));

            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() -> assertThat(subjects()).containsOnlyOnce(subject));
        }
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
