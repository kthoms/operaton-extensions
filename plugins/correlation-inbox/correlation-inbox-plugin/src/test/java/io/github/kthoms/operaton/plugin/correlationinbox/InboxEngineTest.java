/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.plugin.correlationinbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.impl.cfg.TransactionState;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/**
 * Every delivery path of the inbox on an embedded engine (H2): the jobs are run by hand and the clock is
 * set by the test, so each transaction, each backoff delay and each expiry is exact.
 */
class InboxEngineTest {

    static final Instant T0 = Instant.parse("2030-01-01T10:00:00Z");

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .closeEngineAfterAllTests()
            .configurator(cfg -> {
                cfg.setJdbcUrl("jdbc:h2:mem:inbox-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
                CorrelationInboxPlugin plugin = new CorrelationInboxPlugin();
                plugin.setInitialDelay(Duration.ofSeconds(10));
                plugin.setBackoffMultiplier(2.0);
                plugin.setMaxDelay(Duration.ofSeconds(30));
                plugin.setMaxAttempts(5);
                cfg.getProcessEnginePlugins().add(plugin);
            })
            .build();

    final RuntimeService runtime = engine.getRuntimeService();
    final TaskService tasks = engine.getTaskService();
    final ManagementService management = engine.getManagementService();
    final CorrelationInbox inbox = new CorrelationInbox(engine.getProcessEngine());

    @BeforeEach
    void freezeTheClock() {
        at(T0);
        Models.Deliveries.reset();
    }

    @AfterEach
    void cleanUp() throws SQLException {
        ClockUtil.reset();
        for (Deployment deployment :
                engine.getRepositoryService().createDeploymentQuery().list()) {
            engine.getRepositoryService().deleteDeployment(deployment.getId(), true);
        }
        management.createJobQuery().list().forEach(job -> management.deleteJob(job.getId()));
        try (Connection connection =
                        engine.getProcessEngineConfiguration().getDataSource().getConnection();
                Statement statement = connection.createStatement()) {
            statement.executeUpdate("DELETE FROM " + InboxSettings.TABLE);
        }
    }

    // helpers ----------------------------------------------------------------------------------------

    static void at(Instant instant) {
        ClockUtil.setCurrentTime(Date.from(instant));
    }

    void deploy(String name, BpmnModelInstance model) {
        engine.getRepositoryService()
                .createDeployment()
                .addModelInstance(name + ".bpmn", model)
                .deploy();
    }

    void deployForTenant(String tenantId, String name, BpmnModelInstance model) {
        engine.getRepositoryService()
                .createDeployment()
                .tenantId(tenantId)
                .addModelInstance(name + ".bpmn", model)
                .deploy();
    }

    /** Starts the process and completes "prepare", so that it waits for the message. */
    ProcessInstance startWaiting(String key, Map<String, Object> variables) {
        ProcessInstance instance = startAtPrepare(key, variables);
        completePrepare(instance);
        return instance;
    }

    ProcessInstance startAtPrepare(String key, Map<String, Object> variables) {
        return runtime.startProcessInstanceByKey(key, variables);
    }

    void completePrepare(ProcessInstance instance) {
        tasks.complete(tasks.createTaskQuery()
                .processInstanceId(instance.getId())
                .taskDefinitionKey("prepare")
                .singleResult()
                .getId());
    }

    boolean isAtShip(ProcessInstance instance) {
        return tasks.createTaskQuery()
                        .processInstanceId(instance.getId())
                        .taskDefinitionKey("ship")
                        .count()
                == 1;
    }

    /** Runs every job that is due now, one transaction each. */
    void runDueJobs() {
        for (Job job : management.createJobQuery().executable().list()) {
            management.executeJob(job.getId());
        }
    }

    InboxEntry entry(String id) {
        return inbox.find(id).orElseThrow(() -> new AssertionError("no entry " + id));
    }

    List<Job> jobs() {
        return management.createJobQuery().list();
    }

    // delivery ---------------------------------------------------------------------------------------

    @Test
    void deliversAtOnceWhenTheProcessAlreadyWaits() {
        deploy("order", Models.waiting("order"));
        ProcessInstance instance = startWaiting("order", Map.of("orderId", 42L));

        SubmitResult result = inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                .messageId("pay-1")
                .correlationKey("orderId", 42L)
                .variable("paid", true)
                .variable("amount", 99.5d)
                .build());

        assertThat(result.duplicate()).isFalse();
        InboxEntry pending = result.entry();
        assertThat(pending.state()).isEqualTo(InboxState.PENDING);
        assertThat(pending.attempts()).isZero();
        assertThat(pending.createdAt()).isEqualTo(T0);
        assertThat(pending.nextAttemptAt()).isEqualTo(T0);
        assertThat(jobs()).extracting(Job::getId).containsExactly(pending.jobId());
        assertThat(isAtShip(instance)).isFalse();

        runDueJobs();

        InboxEntry delivered = entry(pending.id());
        assertThat(delivered.state()).isEqualTo(InboxState.DELIVERED);
        assertThat(delivered.attempts()).isEqualTo(1);
        assertThat(delivered.deliveredAt()).isEqualTo(T0);
        assertThat(delivered.processInstanceId()).isEqualTo(instance.getId());
        assertThat(delivered.jobId()).isNull();
        assertThat(delivered.nextAttemptAt()).isNull();
        assertThat(delivered.lastError()).isNull();
        assertThat(isAtShip(instance)).isTrue();
        assertThat(runtime.getVariable(instance.getId(), "paid")).isEqualTo(true);
        assertThat(runtime.getVariable(instance.getId(), "amount")).isEqualTo(99.5d);
        assertThat(jobs()).isEmpty();
        assertThat(Models.Deliveries.COUNT).hasValue(1);
    }

    @Test
    void waitsForTheProcessWhenTheMessageArrivesBeforeTheWaitState() {
        deploy("order", Models.waiting("order"));
        ProcessInstance instance = startAtPrepare("order", Map.of("orderId", 7L));
        // without the inbox this is the MismatchingMessageCorrelationException the plugin exists for
        assertThatThrownBy(() -> runtime.createMessageCorrelation(Models.MESSAGE)
                        .processInstanceVariableEquals("orderId", 7L)
                        .correlate())
                .hasMessageContaining("Cannot correlate message");

        InboxEntry entry = inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                        .messageId("early")
                        .correlationKey("orderId", 7L)
                        .build())
                .entry();
        runDueJobs();

        InboxEntry afterFirst = entry(entry.id());
        assertThat(afterFirst.state()).isEqualTo(InboxState.PENDING);
        assertThat(afterFirst.attempts()).isEqualTo(1);
        assertThat(afterFirst.nextAttemptAt()).isEqualTo(T0.plusSeconds(10));
        assertThat(afterFirst.lastError())
                .contains("No process instance waiting for the message matched the correlation keys");
        assertThat(jobs()).hasSize(1);
        assertThat(jobs().get(0).getId()).isEqualTo(afterFirst.jobId());
        assertThat(jobs().get(0).getDuedate()).isEqualTo(Date.from(T0.plusSeconds(10)));

        // the job is not due yet
        runDueJobs();
        assertThat(entry(entry.id()).attempts()).isEqualTo(1);

        completePrepare(instance);
        at(T0.plusSeconds(10));
        runDueJobs();

        InboxEntry delivered = entry(entry.id());
        assertThat(delivered.state()).isEqualTo(InboxState.DELIVERED);
        assertThat(delivered.attempts()).isEqualTo(2);
        assertThat(delivered.processInstanceId()).isEqualTo(instance.getId());
        assertThat(isAtShip(instance)).isTrue();
        assertThat(jobs()).isEmpty();
    }

    @Test
    void backsOffExponentiallyUpToTheMaximumAndThenGivesUp() {
        deploy("order", Models.waiting("order"));
        String id = inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                        .messageId("never")
                        .correlationKey("orderId", 1L)
                        .build())
                .entry()
                .id();

        // delays: 10 s, 20 s, then 30 s (40 s capped) twice; the fifth attempt is the last
        Instant now = T0;
        long[] expectedDelays = {10, 20, 30, 30};
        for (int attempt = 1; attempt <= 4; attempt++) {
            at(now);
            runDueJobs();
            InboxEntry e = entry(id);
            assertThat(e.state()).isEqualTo(InboxState.PENDING);
            assertThat(e.attempts()).isEqualTo(attempt);
            assertThat(e.nextAttemptAt()).isEqualTo(now.plusSeconds(expectedDelays[attempt - 1]));
            now = e.nextAttemptAt();
        }
        at(now);
        runDueJobs();

        InboxEntry dead = entry(id);
        assertThat(dead.state()).isEqualTo(InboxState.DEAD);
        assertThat(dead.deadReason()).isEqualTo(DeadReason.MAX_ATTEMPTS);
        assertThat(dead.attempts()).isEqualTo(5);
        assertThat(dead.jobId()).isNull();
        assertThat(dead.nextAttemptAt()).isNull();
        assertThat(jobs()).isEmpty();
    }

    @Test
    void anEntryExpiresWhenItsTimeToLiveIsUsedUp() {
        String id = inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                        .messageId("short-lived")
                        .correlationKey("orderId", 1L)
                        .ttl(Duration.ofSeconds(25))
                        .build())
                .entry()
                .id();
        assertThat(entry(id).expiresAt()).isEqualTo(T0.plusSeconds(25));

        runDueJobs(); // attempt 1 at 0 s, next at 10 s
        at(T0.plusSeconds(10));
        runDueJobs(); // attempt 2, the next one (30 s) is after the expiry: it is moved to 25 s
        InboxEntry second = entry(id);
        assertThat(second.attempts()).isEqualTo(2);
        assertThat(second.nextAttemptAt()).isEqualTo(T0.plusSeconds(25));

        at(T0.plusSeconds(25));
        runDueJobs();

        InboxEntry dead = entry(id);
        assertThat(dead.state()).isEqualTo(InboxState.DEAD);
        assertThat(dead.deadReason()).isEqualTo(DeadReason.EXPIRED);
        assertThat(dead.attempts()).isEqualTo(2);
        assertThat(dead.lastError()).contains("time to live PT25S");
        assertThat(jobs()).isEmpty();
        assertThat(inbox.list(InboxQuery.create().dead()))
                .extracting(InboxEntry::id)
                .containsExactly(id);
    }

    @Test
    void anExpiredEntryIsNotDeliveredEvenIfAProcessWaitsNow() {
        deploy("order", Models.waiting("order"));
        startWaiting("order", Map.of("orderId", 5L));
        String id = inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                        .correlationKey("orderId", 5L)
                        .ttl(Duration.ofSeconds(5))
                        .build())
                .entry()
                .id();

        at(T0.plusSeconds(5));
        runDueJobs();

        assertThat(entry(id).deadReason()).isEqualTo(DeadReason.EXPIRED);
        assertThat(Models.Deliveries.COUNT).hasValue(0);
    }

    // ambiguity --------------------------------------------------------------------------------------

    @Test
    void moreThanOneMatchIsAHardFailureAndNothingIsDelivered() {
        deploy("order", Models.waiting("order"));
        ProcessInstance first = startWaiting("order", Map.of("orderId", 1L));
        ProcessInstance second = startWaiting("order", Map.of("orderId", 2L));

        String id = inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                        .messageId("ambiguous")
                        .variable("paid", true)
                        .build())
                .entry()
                .id();
        runDueJobs();

        InboxEntry dead = entry(id);
        assertThat(dead.state()).isEqualTo(InboxState.DEAD);
        assertThat(dead.deadReason()).isEqualTo(DeadReason.AMBIGUOUS);
        assertThat(dead.attempts()).isZero();
        assertThat(dead.lastError()).contains("2 executions match");
        assertThat(isAtShip(first)).isFalse();
        assertThat(isAtShip(second)).isFalse();
        assertThat(runtime.getVariable(first.getId(), "paid")).isNull();
        assertThat(jobs()).isEmpty();
        assertThat(Models.Deliveries.COUNT).hasValue(0);
    }

    @Test
    void aDeadEntryCanBeRetriedAfterTheCauseIsGone() {
        deploy("order", Models.waiting("order"));
        ProcessInstance first = startWaiting("order", Map.of("orderId", 1L));
        ProcessInstance second = startWaiting("order", Map.of("orderId", 2L));
        String id = inbox.submit(CorrelationRequest.message(Models.MESSAGE).build())
                .entry()
                .id();
        runDueJobs();
        assertThat(entry(id).deadReason()).isEqualTo(DeadReason.AMBIGUOUS);

        runtime.deleteProcessInstance(second.getId(), "test");
        at(T0.plusSeconds(60));
        InboxEntry retried = inbox.retry(id);

        assertThat(retried.state()).isEqualTo(InboxState.PENDING);
        assertThat(retried.deadReason()).isNull();
        assertThat(retried.attempts()).isZero();
        assertThat(retried.lastError()).isNull();
        assertThat(retried.jobId()).isNotNull();
        runDueJobs();

        InboxEntry delivered = entry(id);
        assertThat(delivered.state()).isEqualTo(InboxState.DELIVERED);
        assertThat(delivered.processInstanceId()).isEqualTo(first.getId());
        assertThat(isAtShip(first)).isTrue();
    }

    @Test
    void retryRestartsTheTimeToLiveOfAnExpiredEntry() {
        String id = inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                        .ttl(Duration.ofSeconds(5))
                        .build())
                .entry()
                .id();
        at(T0.plusSeconds(5));
        runDueJobs();
        assertThat(entry(id).deadReason()).isEqualTo(DeadReason.EXPIRED);

        at(T0.plusSeconds(100));
        InboxEntry retried = inbox.retry(id);

        assertThat(retried.expiresAt()).isEqualTo(T0.plusSeconds(105));
        assertThat(retried.nextAttemptAt()).isEqualTo(T0.plusSeconds(100));
    }

    @Test
    void onlyDeadEntriesCanBeRetried() {
        String id = inbox.submit(CorrelationRequest.message(Models.MESSAGE).build())
                .entry()
                .id();

        assertThatThrownBy(() -> inbox.retry(id))
                .isInstanceOf(CorrelationInboxException.class)
                .hasMessageContaining("Only dead entries can be retried")
                .hasMessageContaining("PENDING");
        assertThatThrownBy(() -> inbox.retry("unknown"))
                .isInstanceOf(CorrelationInboxException.class)
                .hasMessageContaining("no correlation inbox entry");
    }

    // idempotency ------------------------------------------------------------------------------------

    @Test
    void theSameMessageIdIsStoredAndDeliveredOnce() {
        deploy("order", Models.waiting("order"));
        ProcessInstance instance = startWaiting("order", Map.of("orderId", 3L));
        CorrelationRequest request = CorrelationRequest.message(Models.MESSAGE)
                .messageId("pay-3")
                .correlationKey("orderId", 3L)
                .variable("paid", true)
                .build();

        SubmitResult first = inbox.submit(request);
        SubmitResult again = inbox.submit(request);

        assertThat(first.duplicate()).isFalse();
        assertThat(again.duplicate()).isTrue();
        assertThat(again.entry().id()).isEqualTo(first.entry().id());
        assertThat(jobs()).hasSize(1);
        assertThat(inbox.count(InboxQuery.create())).isEqualTo(1);

        runDueJobs();
        assertThat(isAtShip(instance)).isTrue();

        // a redelivery of the same message after it was delivered is recognised too
        SubmitResult late = inbox.submit(request);
        assertThat(late.duplicate()).isTrue();
        assertThat(late.entry().state()).isEqualTo(InboxState.DELIVERED);
        assertThat(jobs()).isEmpty();
        runDueJobs();
        assertThat(Models.Deliveries.COUNT).hasValue(1);
    }

    @Test
    void aMessageIdOfADifferentMessageIsRefused() {
        inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                .messageId("pay-4")
                .correlationKey("orderId", 4L)
                .build());

        assertThatThrownBy(() -> inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                        .messageId("pay-4")
                        .correlationKey("orderId", 5L)
                        .build()))
                .isInstanceOf(CorrelationInboxException.class)
                .hasMessageContaining("pay-4")
                .hasMessageContaining("different message");
        assertThat(inbox.count(InboxQuery.create())).isEqualTo(1);
    }

    @Test
    void withoutAMessageIdEverySubmitIsANewMessage() {
        CorrelationRequest request = CorrelationRequest.message(Models.MESSAGE).build();

        inbox.submit(request);
        inbox.submit(CorrelationRequest.message(Models.MESSAGE).build());

        assertThat(inbox.count(InboxQuery.create())).isEqualTo(2);
    }

    // transactions -----------------------------------------------------------------------------------

    @Test
    void theEntryAndItsJobRollBackWithTheCallersTransaction() {
        CorrelationRequest request = CorrelationRequest.message(Models.MESSAGE)
                .messageId("rolled-back")
                .build();

        assertThatThrownBy(() -> engine.getProcessEngineConfiguration()
                        .getCommandExecutorTxRequired()
                        .execute(commandContext -> {
                            inbox.submit(request);
                            throw new IllegalStateException("the caller fails after submitting");
                        }))
                .hasMessage("the caller fails after submitting");

        assertThat(inbox.findByMessageId("rolled-back")).isEmpty();
        assertThat(jobs()).isEmpty();
    }

    @Test
    void theEntryCommitsWithTheCallersTransaction() {
        CorrelationRequest request = CorrelationRequest.message(Models.MESSAGE)
                .messageId("committed")
                .build();

        engine.getProcessEngineConfiguration().getCommandExecutorTxRequired().execute(commandContext -> {
            inbox.submit(request);
            return null;
        });

        assertThat(inbox.findByMessageId("committed")).isPresent();
        assertThat(jobs()).hasSize(1);
    }

    @Test
    void aFailureInTheReceivingProcessReachesTheEngineAndRollsTheDeliveryBack() {
        deploy("failing", Models.failingAfterTheMessage("failing"));
        ProcessInstance instance = runtime.startProcessInstanceByKey("failing");
        String id = inbox.submit(CorrelationRequest.message(Models.MESSAGE).build())
                .entry()
                .id();
        String jobId = entry(id).jobId();

        // the job fails three times (the default retries): the engine raises an incident
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> management.executeJob(jobId))
                    .hasStackTraceContaining("the receiving process fails on purpose");
        }

        Job job = management.createJobQuery().jobId(jobId).singleResult();
        assertThat(job.getRetries()).isZero();
        List<Incident> incidents =
                runtime.createIncidentQuery().configuration(jobId).list();
        assertThat(incidents).hasSize(1);
        InboxEntry pending = entry(id);
        assertThat(pending.state()).isEqualTo(InboxState.PENDING);
        assertThat(pending.attempts()).isZero();
        // the message was not consumed: the instance still waits at the catch event
        assertThat(runtime.createExecutionQuery()
                        .processInstanceId(instance.getId())
                        .activityId("wait")
                        .count())
                .isEqualTo(1);
    }

    // start events -----------------------------------------------------------------------------------

    @Test
    void aMessageStartEventStartsAnInstance() {
        deploy("starter", Models.startedByMessage("starter"));
        String id = inbox.submit(CorrelationRequest.message("start-order")
                        .businessKey("order-77")
                        .variable("orderId", 77L)
                        .build())
                .entry()
                .id();

        runDueJobs();

        InboxEntry delivered = entry(id);
        assertThat(delivered.state()).isEqualTo(InboxState.DELIVERED);
        ProcessInstance started = runtime.createProcessInstanceQuery()
                .processInstanceId(delivered.processInstanceId())
                .singleResult();
        assertThat(started.getBusinessKey()).isEqualTo("order-77");
        assertThat(runtime.getVariable(started.getId(), "orderId")).isEqualTo(77L);
    }

    @Test
    void aKeyedMessageNeverStartsAnInstanceThroughAMessageStartEventOfTheSameName() {
        // the same message name starts one process and is awaited by another: the correlation keys name the waiting one
        deploy("starter", Models.startedByMessage("starter", Models.MESSAGE));
        deploy("order", Models.waiting("order"));
        ProcessInstance instance = startAtPrepare("order", Map.of("orderId", 7L));

        InboxEntry entry = inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                        .messageId("keyed")
                        .correlationKey("orderId", 7L)
                        .build())
                .entry();
        runDueJobs();

        // not delivered, and above all nothing was started: the engine would have started "starter" here
        InboxEntry waiting = entry(entry.id());
        assertThat(waiting.state()).isEqualTo(InboxState.PENDING);
        assertThat(waiting.attempts()).isEqualTo(1);
        assertThat(runtime.createProcessInstanceQuery()
                        .processDefinitionKey("starter")
                        .count())
                .isZero();

        completePrepare(instance);
        at(T0.plusSeconds(10));
        runDueJobs();

        InboxEntry delivered = entry(entry.id());
        assertThat(delivered.state()).isEqualTo(InboxState.DELIVERED);
        assertThat(delivered.processInstanceId()).isEqualTo(instance.getId());
        assertThat(isAtShip(instance)).isTrue();
        assertThat(runtime.createProcessInstanceQuery()
                        .processDefinitionKey("starter")
                        .count())
                .isZero();
    }

    @Test
    void anUnkeyedMessageStillStartsAnInstanceThroughAMessageStartEvent() {
        deploy("starter", Models.startedByMessage("starter", Models.MESSAGE));
        deploy("order", Models.waiting("order"));

        String id = inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                        .messageId("unkeyed")
                        .businessKey("order-5")
                        .build())
                .entry()
                .id();
        runDueJobs();

        InboxEntry delivered = entry(id);
        assertThat(delivered.state()).isEqualTo(InboxState.DELIVERED);
        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceId(delivered.processInstanceId())
                        .singleResult()
                        .getBusinessKey())
                .isEqualTo("order-5");
        assertThat(runtime.createProcessInstanceQuery()
                        .processDefinitionKey("starter")
                        .count())
                .isEqualTo(1);
    }

    @Test
    void theBusinessKeyIsPartOfTheCorrelation() {
        deploy("order", Models.waiting("order"));
        ProcessInstance a = runtime.startProcessInstanceByKey("order", "key-a");
        ProcessInstance b = runtime.startProcessInstanceByKey("order", "key-b");
        completePrepare(a);
        completePrepare(b);

        inbox.submit(
                CorrelationRequest.message(Models.MESSAGE).businessKey("key-b").build());
        runDueJobs();

        assertThat(isAtShip(b)).isTrue();
        assertThat(isAtShip(a)).isFalse();
    }

    // value types ------------------------------------------------------------------------------------

    @Test
    void variableTypesSurviveTheRoundTrip() {
        Date date = new Date(1_900_000_000_000L);
        deploy("order", Models.waiting("order"));
        ProcessInstance instance = startWaiting("order", Map.of("count", 12, "orderId", 9L, "ref", "R-9"));

        CorrelationRequest request = CorrelationRequest.message(Models.MESSAGE)
                .correlationKey("count", 12)
                .correlationKey("orderId", 9L)
                .correlationKey("ref", "R-9")
                .variable("text", "über")
                .variable("int", 3)
                .variable("long", 4L)
                .variable("double", 1.25d)
                .variable("flag", false)
                .variable("date", date)
                .variable("nothing", null)
                .build();
        InboxEntry stored = inbox.submit(request).entry();
        InboxEntry read = entry(stored.id());

        assertThat(read.correlationKeys()).containsExactlyInAnyOrderEntriesOf(request.correlationKeys());
        assertThat(read.variables()).containsExactlyInAnyOrderEntriesOf(request.variables());
        assertThat(read.variables().get("int")).isInstanceOf(Integer.class);
        assertThat(read.variables().get("long")).isInstanceOf(Long.class);

        runDueJobs();

        assertThat(entry(stored.id()).state()).isEqualTo(InboxState.DELIVERED);
        assertThat(runtime.getVariable(instance.getId(), "int")).isEqualTo(3);
        assertThat(runtime.getVariable(instance.getId(), "long")).isEqualTo(4L);
        assertThat(runtime.getVariable(instance.getId(), "date")).isEqualTo(date);
        assertThat(runtime.getVariable(instance.getId(), "text")).isEqualTo("über");
    }

    @Test
    void unsupportedValueTypesAreRefusedWhenTheRequestIsBuilt() {
        assertThatThrownBy(() -> CorrelationRequest.message(Models.MESSAGE).variable("bad", Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("variable 'bad'")
                .hasMessageContaining("unsupported value");
        assertThatThrownBy(() -> CorrelationRequest.message(Models.MESSAGE).correlationKey("bad", Double.NaN))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not finite");
        assertThatThrownBy(() -> CorrelationRequest.message(" "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("messageName");
        assertThatThrownBy(() -> CorrelationRequest.message(Models.MESSAGE).ttl(Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ttl must be positive");
        assertThatThrownBy(() -> CorrelationRequest.message("x".repeat(256)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at most 255");
    }

    // tenants ----------------------------------------------------------------------------------------

    @Test
    void aTenantRestrictsTheCorrelationAndAmbiguityAcrossTenantsIsHard() {
        deployForTenant("tenant-a", "order", Models.waiting("order"));
        deployForTenant("tenant-b", "order", Models.waiting("order"));
        ProcessInstance a = startTenantInstance("tenant-a");
        ProcessInstance b = startTenantInstance("tenant-b");

        InboxEntry forB = inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                        .tenantId("tenant-b")
                        .correlationKey("orderId", 1L)
                        .build())
                .entry();
        assertThat(forB.tenantId()).isEqualTo("tenant-b");
        assertThat(jobs().get(0).getTenantId()).isEqualTo("tenant-b");
        runDueJobs();

        assertThat(entry(forB.id()).processInstanceId()).isEqualTo(b.getId());
        assertThat(isAtShip(b)).isTrue();
        assertThat(isAtShip(a)).isFalse();

        // another message for the key without tenant: tenant-a and the finished tenant-b instance
        // are no longer both waiting, so it finds exactly tenant-a
        InboxEntry anyTenant = inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                        .correlationKey("orderId", 1L)
                        .build())
                .entry();
        runDueJobs();
        assertThat(entry(anyTenant.id()).processInstanceId()).isEqualTo(a.getId());
    }

    @Test
    void withoutATenantTwoTenantsWaitingIsAmbiguous() {
        deployForTenant("tenant-a", "order", Models.waiting("order"));
        deployForTenant("tenant-b", "order", Models.waiting("order"));
        startTenantInstance("tenant-a");
        startTenantInstance("tenant-b");

        InboxEntry entry = inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                        .correlationKey("orderId", 1L)
                        .build())
                .entry();
        runDueJobs();

        assertThat(entry(entry.id()).deadReason()).isEqualTo(DeadReason.AMBIGUOUS);
    }

    @Test
    void withoutTenantIdMatchesOnlyProcessesWithoutATenant() {
        deploy("order", Models.waiting("order"));
        deployForTenant("tenant-a", "tenant-order", Models.waiting("tenant-order"));
        ProcessInstance plain = startWaiting("order", Map.of("orderId", 1L));
        runtime.createProcessInstanceByKey("tenant-order")
                .processDefinitionTenantId("tenant-a")
                .setVariable("orderId", 1L)
                .execute();
        completeAllPrepareTasks();

        InboxEntry entry = inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                        .withoutTenantId()
                        .correlationKey("orderId", 1L)
                        .build())
                .entry();
        assertThat(entry.withoutTenant()).isTrue();
        runDueJobs();

        assertThat(entry(entry.id()).processInstanceId()).isEqualTo(plain.getId());
    }

    private ProcessInstance startTenantInstance(String tenantId) {
        ProcessInstance instance = runtime.createProcessInstanceByKey("order")
                .processDefinitionTenantId(tenantId)
                .setVariable("orderId", 1L)
                .execute();
        completePrepare(instance);
        return instance;
    }

    private void completeAllPrepareTasks() {
        tasks.createTaskQuery().taskDefinitionKey("prepare").list().forEach(task -> tasks.complete(task.getId()));
    }

    // queries and housekeeping -----------------------------------------------------------------------

    @Test
    void entriesAreQueryableByStateAndAttributes() {
        deploy("order", Models.waiting("order"));
        startWaiting("order", Map.of("orderId", 1L));
        String delivered = inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                        .messageId("m-delivered")
                        .correlationKey("orderId", 1L)
                        .build())
                .entry()
                .id();
        at(T0.plusSeconds(1));
        String pending = inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                        .messageId("m-pending")
                        .correlationKey("orderId", 99L)
                        .tenantId("t1")
                        .build())
                .entry()
                .id();
        at(T0.plusSeconds(2));
        String dead = inbox.submit(CorrelationRequest.message("other")
                        .messageId("m-dead")
                        .ttl(Duration.ofSeconds(1))
                        .build())
                .entry()
                .id();
        at(T0.plusSeconds(3));
        runDueJobs();

        assertThat(inbox.list(InboxQuery.create().delivered()))
                .extracting(InboxEntry::id)
                .containsExactly(delivered);
        assertThat(inbox.list(InboxQuery.create().pending()))
                .extracting(InboxEntry::id)
                .containsExactly(pending);
        assertThat(inbox.list(InboxQuery.create().dead()))
                .extracting(InboxEntry::id)
                .containsExactly(dead);
        assertThat(inbox.list(InboxQuery.create().deadBecause(DeadReason.EXPIRED)))
                .extracting(InboxEntry::id)
                .containsExactly(dead);
        assertThat(inbox.list(InboxQuery.create().deadBecause(DeadReason.AMBIGUOUS)))
                .isEmpty();
        assertThat(inbox.list(InboxQuery.create().pending().dead()))
                .extracting(InboxEntry::id)
                .containsExactly(pending, dead);
        assertThat(inbox.list(InboxQuery.create()))
                .extracting(InboxEntry::id)
                .containsExactly(delivered, pending, dead);
        assertThat(inbox.list(InboxQuery.create().newestFirst()))
                .extracting(InboxEntry::id)
                .containsExactly(dead, pending, delivered);
        assertThat(inbox.list(InboxQuery.create().limit(1).offset(1)))
                .extracting(InboxEntry::id)
                .containsExactly(pending);
        assertThat(inbox.list(InboxQuery.create().messageName("other"))).hasSize(1);
        assertThat(inbox.list(InboxQuery.create().tenantId("t1"))).hasSize(1);
        assertThat(inbox.list(InboxQuery.create().messageId("m-dead"))).hasSize(1);
        assertThat(inbox.count(InboxQuery.create())).isEqualTo(3);
        assertThat(inbox.count(InboxQuery.create().limit(1).dead())).isEqualTo(1);
        assertThat(inbox.findByMessageId("m-pending"))
                .get()
                .extracting(InboxEntry::id)
                .isEqualTo(pending);
        assertThat(inbox.find("nope")).isEmpty();
    }

    @Test
    void deletingAPendingEntryCancelsItsJob() {
        String id = inbox.submit(CorrelationRequest.message(Models.MESSAGE).build())
                .entry()
                .id();
        assertThat(jobs()).hasSize(1);

        inbox.delete(id);

        assertThat(inbox.find(id)).isEmpty();
        assertThat(jobs()).isEmpty();
    }

    @Test
    void deletingADeadEntryRemovesIt() {
        String id = inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                        .ttl(Duration.ofSeconds(1))
                        .build())
                .entry()
                .id();
        at(T0.plusSeconds(1));
        runDueJobs();
        assertThat(entry(id).state()).isEqualTo(InboxState.DEAD);

        inbox.delete(id);

        assertThat(inbox.find(id)).isEmpty();
        assertThatThrownBy(() -> inbox.delete(id))
                .isInstanceOf(CorrelationInboxException.class)
                .hasMessageContaining("no correlation inbox entry");
    }

    @Test
    void deliveredEntriesCanBePurgedByAge() {
        deploy("order", Models.waiting("order"));
        startWaiting("order", Map.of("orderId", 1L));
        startWaiting("order", Map.of("orderId", 2L));
        inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                .messageId("old")
                .correlationKey("orderId", 1L)
                .build());
        runDueJobs();
        at(T0.plusSeconds(3600));
        inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                .messageId("recent")
                .correlationKey("orderId", 2L)
                .build());
        runDueJobs();

        int deleted = inbox.deleteDeliveredBefore(T0.plusSeconds(1800));

        assertThat(deleted).isEqualTo(1);
        assertThat(inbox.findByMessageId("old")).isEmpty();
        assertThat(inbox.findByMessageId("recent")).isPresent();
    }

    @Test
    void aStaleJobOfADeliveredEntryDoesNothing() {
        deploy("order", Models.waiting("order"));
        startWaiting("order", Map.of("orderId", 1L));
        String id = inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                        .correlationKey("orderId", 1L)
                        .build())
                .entry()
                .id();
        String jobId = entry(id).jobId();
        runDueJobs();
        assertThat(entry(id).state()).isEqualTo(InboxState.DELIVERED);

        // a job for a settled entry (an operator re-created one, or an old job came back) is a no-op
        InboxJobFixture.scheduleFor(engine, id);
        runDueJobs();

        assertThat(entry(id).state()).isEqualTo(InboxState.DELIVERED);
        assertThat(entry(id).attempts()).isEqualTo(1);
        assertThat(jobId).isNotNull();
        assertThat(Models.Deliveries.COUNT).hasValue(1);
        assertThat(jobs()).isEmpty();
    }

    @Test
    void aJobWhoseEntryWasDeletedFailsLoudly() {
        String id = inbox.submit(CorrelationRequest.message(Models.MESSAGE).build())
                .entry()
                .id();
        String jobId = entry(id).jobId();
        // someone removes the row behind the plugin's back
        InboxJobFixture.deleteRow(engine, id);

        assertThatThrownBy(() -> management.executeJob(jobId))
                .hasStackTraceContaining("does not exist; it was deleted while its job was still scheduled");
    }

    // standalone rollback of JDBC-only commands (M1) -------------------------------------------------

    private <T> T inCallersTransactionThatFails(java.util.function.Supplier<T> work) {
        return engine.getProcessEngineConfiguration()
                .getCommandExecutorTxRequired()
                .execute(commandContext -> {
                    work.get();
                    throw new IllegalStateException("the caller fails after the inbox call");
                });
    }

    @Test
    void deletingADeadEntryRollsBackWithTheCallersTransaction() {
        String id = inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                        .ttl(Duration.ofSeconds(1))
                        .build())
                .entry()
                .id();
        at(T0.plusSeconds(1));
        runDueJobs();
        assertThat(entry(id).state()).isEqualTo(InboxState.DEAD);

        // deleting a dead entry writes only plain JDBC: MyBatis' session is not dirty, so only the
        // plugin's rollback hook keeps the delete from being committed by the connection's close
        assertThatThrownBy(() -> inCallersTransactionThatFails(() -> {
                    inbox.delete(id);
                    return null;
                }))
                .hasMessage("the caller fails after the inbox call");

        assertThat(inbox.find(id)).isPresent();
    }

    @Test
    void purgingDeliveredEntriesRollsBackWithTheCallersTransaction() {
        deploy("order", Models.waiting("order"));
        startWaiting("order", Map.of("orderId", 1L));
        inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                .messageId("delivered")
                .correlationKey("orderId", 1L)
                .build());
        runDueJobs();
        assertThat(inbox.findByMessageId("delivered").orElseThrow().state()).isEqualTo(InboxState.DELIVERED);

        assertThatThrownBy(() -> inCallersTransactionThatFails(() -> {
                    assertThat(inbox.deleteDeliveredBefore(T0.plusSeconds(3600)))
                            .isEqualTo(1);
                    return null;
                }))
                .hasMessage("the caller fails after the inbox call");

        assertThat(inbox.findByMessageId("delivered")).isPresent();
        assertThat(inbox.deleteDeliveredBefore(T0.plusSeconds(3600))).isEqualTo(1);
    }

    @Test
    void aCommitOfAJdbcOnlyCommandIsStillCommitted() {
        String id = inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                        .ttl(Duration.ofSeconds(1))
                        .build())
                .entry()
                .id();
        at(T0.plusSeconds(1));
        runDueJobs();

        engine.getProcessEngineConfiguration().getCommandExecutorTxRequired().execute(commandContext -> {
            inbox.delete(id);
            return null;
        });

        assertThat(inbox.find(id)).isEmpty();
    }

    // one registration per command (M2) --------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private static int listeners(CommandContext commandContext, TransactionState state)
            throws ReflectiveOperationException {
        java.lang.reflect.Field field =
                org.operaton.bpm.engine.impl.cfg.standalone.StandaloneTransactionContext.class.getDeclaredField(
                        "stateTransactionListeners");
        field.setAccessible(true);
        Map<TransactionState, List<?>> listeners =
                (Map<TransactionState, List<?>>) field.get(commandContext.getTransactionContext());
        return listeners.getOrDefault(state, List.of()).size();
    }

    @Test
    void theCommitAndRollbackHooksAreRegisteredOncePerCommand() {
        int[] counts = new int[4];
        engine.getProcessEngineConfiguration().getCommandExecutorTxRequired().execute(commandContext -> {
            try {
                inbox.submit(CorrelationRequest.message(Models.MESSAGE).build());
                counts[0] = listeners(commandContext, TransactionState.COMMITTING);
                counts[1] = listeners(commandContext, TransactionState.ROLLINGBACK);
                for (int i = 0; i < 5; i++) {
                    inbox.submit(CorrelationRequest.message(Models.MESSAGE).build());
                    inbox.count(InboxQuery.create());
                }
                counts[2] = listeners(commandContext, TransactionState.COMMITTING);
                counts[3] = listeners(commandContext, TransactionState.ROLLINGBACK);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
            return null;
        });

        assertThat(counts[2]).as("COMMITTING listeners after 6 submits").isEqualTo(counts[0]);
        assertThat(counts[3]).as("ROLLINGBACK listeners after 6 submits").isEqualTo(counts[1]);
        assertThat(inbox.count(InboxQuery.create())).isEqualTo(6);
    }

    // a deleted delivery job (M3) --------------------------------------------------------------------

    @Test
    void anOperatorDeletingTheJobKillsThePendingEntryAndRetryRecoversIt() {
        deploy("order", Models.waiting("order"));
        ProcessInstance instance = startWaiting("order", Map.of("orderId", 8L));
        String id = inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                        .correlationKey("orderId", 8L)
                        .build())
                .entry()
                .id();
        String jobId = entry(id).jobId();

        management.deleteJob(jobId);

        InboxEntry dead = entry(id);
        assertThat(dead.state()).isEqualTo(InboxState.DEAD);
        assertThat(dead.deadReason()).isEqualTo(DeadReason.JOB_DELETED);
        assertThat(dead.lastError()).contains(jobId).contains("was deleted");
        assertThat(dead.jobId()).isNull();
        assertThat(jobs()).isEmpty();

        InboxEntry retried = inbox.retry(id);
        assertThat(retried.state()).isEqualTo(InboxState.PENDING);
        assertThat(retried.jobId()).isNotNull().isNotEqualTo(jobId);
        runDueJobs();
        assertThat(entry(id).state()).isEqualTo(InboxState.DELIVERED);
        assertThat(isAtShip(instance)).isTrue();
        assertThat(Models.Deliveries.COUNT).hasValue(1);
    }

    @Test
    void theNormalDeletionOfARunJobAndOfARescheduledJobDoNotKillTheEntry() {
        String id = inbox.submit(CorrelationRequest.message(Models.MESSAGE).build())
                .entry()
                .id();

        runDueJobs();

        InboxEntry pending = entry(id);
        assertThat(pending.state()).isEqualTo(InboxState.PENDING);
        assertThat(pending.attempts()).isEqualTo(1);
        assertThat(jobs()).extracting(Job::getId).containsExactly(pending.jobId());
    }

    @Test
    void anEntryWhoseJobIsAlreadyGoneCanBeDeleted() {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(CorrelationInboxJobHandler.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            String id = inbox.submit(CorrelationRequest.message(Models.MESSAGE).build())
                    .entry()
                    .id();
            String jobId = entry(id).jobId();
            // the job vanishes without the engine's delete path (SQL by hand): no onDelete
            try (Connection connection = engine.getProcessEngineConfiguration()
                            .getDataSource()
                            .getConnection();
                    java.sql.PreparedStatement statement =
                            connection.prepareStatement("DELETE FROM ACT_RU_JOB WHERE ID_ = ?")) {
                statement.setString(1, jobId);
                assertThat(statement.executeUpdate()).isEqualTo(1);
            } catch (SQLException e) {
                throw new AssertionError(e);
            }
            assertThat(entry(id).state()).isEqualTo(InboxState.PENDING);

            inbox.delete(id);

            assertThat(inbox.find(id)).isEmpty();
            assertThat(appender.list)
                    .filteredOn(event -> event.getLevel() == ch.qos.logback.classic.Level.WARN)
                    .extracting(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
                    .anyMatch(message -> message.contains(jobId) && message.contains(id));
        } finally {
            logger.detachAppender(appender);
        }
    }

    // queries (m6) and values (m7) -------------------------------------------------------------------

    @Test
    void deadBecauseCombinedWithAnotherStateKeepsTheEntriesOfThatState() {
        String pending = inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                        .messageId("p")
                        .build())
                .entry()
                .id();
        String expired = inbox.submit(CorrelationRequest.message("other")
                        .messageId("e")
                        .ttl(Duration.ofSeconds(1))
                        .build())
                .entry()
                .id();
        at(T0.plusSeconds(1));
        management.executeJob(entry(expired).jobId());
        assertThat(entry(expired).deadReason()).isEqualTo(DeadReason.EXPIRED);

        assertThat(inbox.list(InboxQuery.create().pending().deadBecause(DeadReason.EXPIRED)))
                .extracting(InboxEntry::id)
                .containsExactlyInAnyOrder(pending, expired);
        assertThat(inbox.list(InboxQuery.create().pending().deadBecause(DeadReason.AMBIGUOUS)))
                .extracting(InboxEntry::id)
                .containsExactly(pending);
        assertThat(inbox.list(InboxQuery.create().deadBecause(DeadReason.EXPIRED)))
                .extracting(InboxEntry::id)
                .containsExactly(expired);
        assertThat(inbox.count(InboxQuery.create().pending().deadBecause(DeadReason.EXPIRED)))
                .isEqualTo(2);
    }

    @Test
    void aResendCarryingADateSubclassIsTheSameMessage() {
        Date plain = new Date(1_900_000_000_000L);
        inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                .messageId("dates")
                .correlationKey("at", plain)
                .variable("when", plain)
                .build());

        SubmitResult again = inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                .messageId("dates")
                .correlationKey("at", new java.sql.Timestamp(plain.getTime()))
                .variable("when", new java.sql.Date(plain.getTime()))
                .build());

        assertThat(again.duplicate()).isTrue();
        assertThat(inbox.count(InboxQuery.create())).isEqualTo(1);
    }

    @Test
    void unboundedDurationsAreRefusedWhenTheRequestIsBuilt() {
        assertThatThrownBy(() -> CorrelationRequest.message(Models.MESSAGE).ttl(Duration.ofDays(36_501)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ttl must not be longer than");
        assertThat(CorrelationRequest.message(Models.MESSAGE)
                        .ttl(Duration.ofDays(36_500))
                        .build()
                        .ttl())
                .isEqualTo(Duration.ofDays(36_500));
    }
}
