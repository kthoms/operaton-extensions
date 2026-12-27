/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.plugin.camundabridge.CamundaBridgePlugin;
import jakarta.mail.FolderNotFoundException;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.stream.Collectors;
import org.camunda.bpm.extension.mail.MailConnectorException;
import org.camunda.bpm.extension.mail.config.JakartaMailProperties;
import org.camunda.bpm.extension.mail.dto.Mail;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The released Camunda 7 mail extension (camunda-bpm-mail-core) on an Operaton engine, wired the way its README does
 * it:
 * the connect engine plugin, the extension jar on the class path, and its configuration properties. The mail server is
 * Mailpit.
 */
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MailVerificationTest {

    private static final String POP3_USER = "ada";
    private static final String POP3_PASSWORD = "secret";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @Container
    static final GenericContainer<?> MAILPIT = new GenericContainer<>("axllent/mailpit:v1.21")
            .withExposedPorts(1025, 1110, 8025)
            .withEnv("MP_POP3_AUTH", POP3_USER + ":" + POP3_PASSWORD)
            .waitingFor(Wait.forHttp("/readyz").forPort(8025).withStartupTimeout(Duration.ofSeconds(60)));

    static ProcessEngine engine;

    @BeforeAll
    static void startEngine() {
        // the extension reads its settings once, from the properties set here (or from mail-config.properties)
        Properties mail = new Properties();
        mail.setProperty("mail.smtp.host", MAILPIT.getHost());
        mail.setProperty("mail.smtp.port", String.valueOf(MAILPIT.getMappedPort(1025)));
        mail.setProperty("mail.smtp.connectiontimeout", "3000");
        mail.setProperty("mail.smtp.timeout", "3000");
        mail.setProperty("mail.store.protocol", "pop3");
        mail.setProperty("mail.pop3.host", MAILPIT.getHost());
        mail.setProperty("mail.pop3.port", String.valueOf(MAILPIT.getMappedPort(1110)));
        mail.setProperty("mail.pop3.connectiontimeout", "3000");
        mail.setProperty("mail.pop3.timeout", "3000");
        mail.setProperty("mail.user", POP3_USER);
        mail.setProperty("mail.password", POP3_PASSWORD);
        mail.setProperty("mail.sender", "shop@example.org");
        JakartaMailProperties.set(mail);

        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        String name = "mail-" + UUID.randomUUID();
        cfg.setProcessEngineName(name);
        cfg.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        cfg.setDatabaseSchemaUpdate("true");
        cfg.setJobExecutorActivate(false);
        cfg.setHistory("none");
        cfg.setEnforceHistoryTimeToLive(false);
        cfg.setProcessEnginePlugins(
                List.<ProcessEnginePlugin>of(new ConnectProcessEnginePlugin(), new CamundaBridgePlugin()));
        engine = cfg.buildProcessEngine();
    }

    @AfterAll
    static void stopEngine() {
        engine.close();
    }

    @BeforeEach
    void emptyMailbox() throws Exception {
        // the container is stopped only by the last test (mailpitDownFailsServiceTaskWithIncident), after its own
        // BeforeEach: a stopped container here is a broken test setup, not something to skip
        assertThat(MAILPIT.isRunning()).as("Mailpit container is running").isTrue();
        HttpResponse<String> response = HTTP.send(
                HttpRequest.newBuilder(mailpit("/api/v1/messages")).DELETE().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("Mailpit DELETE /api/v1/messages").isEqualTo(200);
    }

    @Test
    @Order(1)
    void sendMailConnectorDeliversMail() throws Exception {
        deploy(
                "send",
                process(
                        "send",
                        false,
                        task(
                                "sendTask",
                                "mail-send",
                                Map.of(
                                        "from", "shop@example.org",
                                        "to", "${to}",
                                        "subject", "${subject}",
                                        "text", "Your order is on its way."),
                                Map.of())));

        engine.getRuntimeService()
                .startProcessInstanceByKey("send", Map.of("to", "ada@example.org", "subject", "Order 42"));

        awaitMessages(1);
        JsonNode body = mailbox();
        assertThat(subjects(body)).containsExactly("Order 42");
        assertThat(recipients(body)).containsExactly("ada@example.org");
    }

    @Test
    @Order(2)
    void pollMailConnectorReturnsMails() throws Exception {
        deploy(
                "poll",
                process(
                        "poll",
                        false,
                        task("pollTask", "mail-poll", Map.of("folder", "INBOX"), Map.of("mails", "${mails}"))));
        deliver("Order 43");
        awaitMessages(1);

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("poll");

        List<Mail> mails = mails(instance);
        assertThat(mails).hasSize(1);
        assertThat(mails.get(0).getSubject()).isEqualTo("Order 43");
    }

    @Test
    @Order(3)
    void deleteMailConnectorRemovesMail() throws Exception {
        deploy(
                "pollAndDelete",
                process(
                        "pollAndDelete",
                        false,
                        task("pollTask", "mail-poll", Map.of("folder", "INBOX"), Map.of("mails", "${mails}"))
                                + task(
                                        "deleteTask",
                                        "mail-delete",
                                        Map.of("folder", "INBOX", "mails", "${mails}"),
                                        Map.of())));
        deliver("Order 44");
        awaitMessages(1);

        engine.getRuntimeService().startProcessInstanceByKey("pollAndDelete");

        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(count()).isZero());
    }

    @Test
    @Order(4)
    void sendWithInvalidRecipientFailsWithConnectorError() throws Exception {
        deploy(
                "invalid",
                process(
                        "invalid",
                        false,
                        task(
                                "sendTask",
                                "mail-send",
                                Map.of(
                                        "from",
                                        "shop@example.org",
                                        "to",
                                        "not an address",
                                        "subject",
                                        "Order 45",
                                        "text",
                                        "x"),
                                Map.of())));

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("invalid"))
                .isExactlyInstanceOf(MailConnectorException.class)
                .hasMessage("Failed to send mail: Local address contains control or whitespace")
                .cause()
                .isInstanceOf(AddressException.class)
                .extracting(cause -> ((AddressException) cause).getRef())
                .isEqualTo("not an address");
        assertThat(count()).isZero();
    }

    /**
     * A failure of the released extension reaches the caller as the extension's own exception, with its cause chain
     * intact: the bridge does not wrap what the foreign connector throws. Mailpit's POP3 serves INBOX only, so any
     * other
     * folder fails in the extension's mail service; the message names the rule, not the requested folder.
     */
    @Test
    @Order(5)
    void pollMissingFolderFailsWithForeignConnectorException() {
        deploy(
                "missingFolder",
                process(
                        "missingFolder",
                        false,
                        task("pollTask", "mail-poll", Map.of("folder", "NoSuchFolder"), Map.of("mails", "${mails}"))));

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("missingFolder"))
                .isExactlyInstanceOf(MailConnectorException.class)
                .hasMessage("Failed to poll mails: folder is not INBOX")
                .cause()
                .isExactlyInstanceOf(FolderNotFoundException.class)
                .hasMessage("folder is not INBOX");
    }

    @Test
    @Order(6)
    void mailpitDownFailsServiceTaskWithIncident() {
        deploy(
                "down",
                process(
                        "down",
                        true,
                        task(
                                "sendTask",
                                "mail-send",
                                Map.of(
                                        "from",
                                        "shop@example.org",
                                        "to",
                                        "ada@example.org",
                                        "subject",
                                        "Order 46",
                                        "text",
                                        "x"),
                                Map.of())));
        MAILPIT.stop();

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("down");
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        // the job executor is off: one retry left, and its failure takes the job to retries 0 and raises the incident
        engine.getManagementService().setJobRetries(job.getId(), 1);
        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasStackTraceContaining("Connection refused");

        Incident incident = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(incident.getIncidentType()).isEqualTo(Incident.FAILED_JOB_HANDLER_TYPE);
        // the extension's own message; the refused connection is the root cause in the job's stack trace (asserted
        // above)
        assertThat(incident.getIncidentMessage()).startsWith("Failed to send mail: Couldn't connect to host");
        assertThat(engine.getManagementService()
                        .createJobQuery()
                        .jobId(job.getId())
                        .singleResult()
                        .getRetries())
                .isZero();
    }

    // BPMN ///////////////////////////////////////////////////////////////////

    private static void deploy(String key, String bpmn) {
        engine.getRepositoryService()
                .createDeployment()
                .addString(key + ".bpmn", bpmn)
                .deploy();
    }

    /** A process: start, the given service tasks in order, a user task that keeps the variables, end. */
    private static String process(String key, boolean asyncBefore, String tasks) {
        String firstTask = tasks.substring(tasks.indexOf("id=\"") + 4, tasks.indexOf('"', tasks.indexOf("id=\"") + 4));
        List<String> ids = tasks.lines()
                .filter(line -> line.contains("<serviceTask"))
                .map(line -> line.substring(line.indexOf("id=\"") + 4, line.indexOf('"', line.indexOf("id=\"") + 4)))
                .toList();
        StringBuilder flows =
                new StringBuilder("<sequenceFlow id=\"f0\" sourceRef=\"start\" targetRef=\"" + firstTask + "\"/>\n");
        for (int i = 0; i < ids.size(); i++) {
            String target = i + 1 < ids.size() ? ids.get(i + 1) : "after";
            flows.append("<sequenceFlow id=\"f" + (i + 1) + "\" sourceRef=\"" + ids.get(i) + "\" targetRef=\"" + target
                    + "\"/>\n");
        }
        flows.append("<sequenceFlow id=\"fEnd\" sourceRef=\"after\" targetRef=\"end\"/>\n");
        String body =
                asyncBefore ? tasks.replace("<serviceTask ", "<serviceTask operaton:asyncBefore=\"true\" ") : tasks;
        return """
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:operaton="http://operaton.org/schema/1.0/bpmn"
                             targetNamespace="http://operaton.org/extensions/camunda-bridge/mail">
                  <process id="%s" isExecutable="true">
                    <startEvent id="start"/>
                    %s
                    %s
                    <userTask id="after"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """.formatted(key, body, flows);
    }

    private static String task(String id, String connectorId, Map<String, String> inputs, Map<String, String> outputs) {
        String in = inputs.entrySet().stream()
                .map(e -> "<operaton:inputParameter name=\"" + e.getKey() + "\">" + e.getValue()
                        + "</operaton:inputParameter>")
                .collect(Collectors.joining());
        String out = outputs.entrySet().stream()
                .map(e -> "<operaton:outputParameter name=\"" + e.getKey() + "\">" + e.getValue()
                        + "</operaton:outputParameter>")
                .collect(Collectors.joining());
        return "<serviceTask id=\"" + id + "\"><extensionElements><operaton:connector><operaton:inputOutput>" + in + out
                + "</operaton:inputOutput><operaton:connectorId>" + connectorId
                + "</operaton:connectorId></operaton:connector></extensionElements></serviceTask>\n";
    }

    @SuppressWarnings("unchecked")
    private static List<Mail> mails(ProcessInstance instance) {
        return (List<Mail>) engine.getRuntimeService().getVariable(instance.getId(), "mails");
    }

    // Mailpit ////////////////////////////////////////////////////////////////

    private static URI mailpit(String path) {
        return URI.create("http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025) + path);
    }

    /** Mailpit's message list. */
    private static JsonNode mailbox() throws IOException, InterruptedException {
        HttpResponse<String> response = HTTP.send(
                HttpRequest.newBuilder(mailpit("/api/v1/messages")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("Mailpit GET /api/v1/messages").isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static int count() throws IOException, InterruptedException {
        JsonNode total = mailbox().get("messages_count");
        assertThat(total).as("messages_count in the Mailpit message list").isNotNull();
        return total.asInt();
    }

    private static List<String> subjects(JsonNode mailbox) {
        List<String> subjects = new ArrayList<>();
        mailbox.get("messages")
                .forEach(message -> subjects.add(message.get("Subject").asText()));
        return subjects;
    }

    /** The addresses of every recipient of every message, in order. */
    private static List<String> recipients(JsonNode mailbox) {
        List<String> addresses = new ArrayList<>();
        mailbox.get("messages")
                .forEach(message -> message.get("To")
                        .forEach(to -> addresses.add(to.get("Address").asText())));
        return addresses;
    }

    private static void awaitMessages(int expected) {
        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(count()).isEqualTo(expected));
    }

    /** Puts a mail into the mailbox without the extension under test. */
    private static void deliver(String subject) throws Exception {
        Properties smtp = new Properties();
        smtp.setProperty("mail.smtp.host", MAILPIT.getHost());
        smtp.setProperty("mail.smtp.port", String.valueOf(MAILPIT.getMappedPort(1025)));
        MimeMessage message = new MimeMessage(Session.getInstance(smtp));
        message.setFrom(new InternetAddress("customer@example.org"));
        message.setRecipient(Message.RecipientType.TO, new InternetAddress("support@example.org"));
        message.setSubject(subject);
        message.setText("Where is my order?");
        Transport.send(message);
    }
}
