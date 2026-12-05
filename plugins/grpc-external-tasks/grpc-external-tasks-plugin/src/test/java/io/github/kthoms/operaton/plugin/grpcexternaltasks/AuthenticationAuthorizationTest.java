/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.CompleteRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.ExtendLockRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.GetBinaryVariableRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.HandleBpmnErrorRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.HandleFailureRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.LockedTask;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.UnlockRequest;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.authorization.Authorization;
import org.operaton.bpm.engine.authorization.Permissions;
import org.operaton.bpm.engine.authorization.Resources;

/** Who may call, and what the engine's authorization lets that user do. */
class AuthenticationAuthorizationTest {

    private static Status statusOf(Supplier<?> call) {
        try {
            call.get();
        } catch (StatusRuntimeException e) {
            return e.getStatus();
        }
        throw new AssertionError("the call succeeded");
    }

    private static CompleteRequest complete(String id) {
        return CompleteRequest.newBuilder().setId(id).setWorkerId("w1").build();
    }

    private static LockedTask lock(TestEngine env, String token, String worker) throws InterruptedException {
        try (FetchStream stream = new FetchStream(env.async(token))) {
            stream.send(FetchStream.request(worker, "charge", 30_000, 1).build());
            return stream.nextResponse().getTasks(0);
        }
    }

    @Test
    void aCallWithoutCredentialsIsRefusedUnlessAnonymousAccessIsAllowed() throws Exception {
        try (TestEngine env = TestEngine.start()) {
            assertThat(statusOf(() -> env.blocking(null).complete(complete("x"))))
                    .extracting(Status::getCode, Status::getDescription)
                    .containsExactly(Status.Code.UNAUTHENTICATED, "authentication required");
            try (FetchStream stream = new FetchStream(env.async(null))) {
                stream.send(FetchStream.request("w1", "charge", 1000, 1).build());
                assertThat(stream.nextEnd().getCode()).isEqualTo(Status.Code.UNAUTHENTICATED);
            }
        }
    }

    @Test
    void aWrongTokenIsRefusedAndNeverFallsThroughToAnonymousAccess() {
        try (TestEngine env = TestEngine.start(p -> p.setAllowAnonymous(true))) {
            assertThat(statusOf(() -> env.blocking("not-a-token-0123456789").complete(complete("x"))))
                    .extracting(Status::getCode, Status::getDescription)
                    .containsExactly(Status.Code.UNAUTHENTICATED, "invalid credentials");
            // a token of the right length, with a bit flipped
            String flipped = TestEngine.WORKER_TOKEN.substring(0, TestEngine.WORKER_TOKEN.length() - 1) + "0";
            assertThat(statusOf(() -> env.blocking(flipped).complete(complete("x")))
                            .getCode())
                    .isEqualTo(Status.Code.UNAUTHENTICATED);
        }
    }

    @Test
    void anAuthorizationHeaderThatIsNotABearerTokenIsRefused() {
        try (TestEngine env = TestEngine.start(p -> p.setAllowAnonymous(true))) {
            io.grpc.Metadata headers = new io.grpc.Metadata();
            headers.put(BearerTokenAuthenticator.AUTHORIZATION, "Basic YWxpY2U6c2VjcmV0");
            var stub = io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.ExternalTaskServiceGrpc.newBlockingStub(
                            env.channel(null))
                    .withInterceptors(io.grpc.stub.MetadataUtils.newAttachHeadersInterceptor(headers));
            assertThat(statusOf(() -> stub.complete(complete("x"))).getCode()).isEqualTo(Status.Code.UNAUTHENTICATED);
        }
    }

    @Test
    void theEngineAuthorizationOfTheAuthenticatedUserApplies() throws Exception {
        try (TestEngine env = TestEngine.start()) {
            env.startOrder(Map.of());
            LockedTask task = lock(env, TestEngine.WORKER_TOKEN, "w1");

            // nobody has no permission on the process: its calls are refused by the engine
            assertThat(statusOf(() -> env.blocking(TestEngine.NOBODY_TOKEN).complete(complete(task.getId())))
                            .getCode())
                    .isEqualTo(Status.Code.PERMISSION_DENIED);
            assertThat(statusOf(() -> env.blocking(TestEngine.NOBODY_TOKEN)
                                    .unlock(UnlockRequest.newBuilder()
                                            .setId(task.getId())
                                            .build()))
                            .getCode())
                    .isEqualTo(Status.Code.PERMISSION_DENIED);
            env.blocking(TestEngine.WORKER_TOKEN).complete(complete(task.getId()));
        }
    }

    /** Class guard: every unary RPC runs as the authenticated user, so each one is refused for a user without permissions. */
    @Test
    void everyUnaryCallIsRefusedByTheEngineForAUserWithoutPermissions() throws Exception {
        try (TestEngine env = TestEngine.start()) {
            env.startOrder(Map.of());
            LockedTask task = lock(env, TestEngine.WORKER_TOKEN, "w1");
            String executionId = env.engine
                    .getExternalTaskService()
                    .createExternalTaskQuery()
                    .singleResult()
                    .getExecutionId();
            env.engine.getRuntimeService().setVariableLocal(executionId, "bin", new byte[] {1, 2, 3});
            var nobody = env.blocking(TestEngine.NOBODY_TOKEN);

            Map<String, Supplier<?>> calls = new java.util.LinkedHashMap<>();
            calls.put("Complete", () -> nobody.complete(complete(task.getId())));
            calls.put(
                    "Unlock",
                    () -> nobody.unlock(
                            UnlockRequest.newBuilder().setId(task.getId()).build()));
            calls.put(
                    "HandleFailure",
                    () -> nobody.handleFailure(HandleFailureRequest.newBuilder()
                            .setId(task.getId())
                            .setWorkerId("w1")
                            .setRetries(1)
                            .build()));
            calls.put(
                    "HandleBpmnError",
                    () -> nobody.handleBpmnError(HandleBpmnErrorRequest.newBuilder()
                            .setId(task.getId())
                            .setWorkerId("w1")
                            .setErrorCode("E")
                            .build()));
            calls.put(
                    "ExtendLock",
                    () -> nobody.extendLock(ExtendLockRequest.newBuilder()
                            .setId(task.getId())
                            .setWorkerId("w1")
                            .setDuration(1000)
                            .build()));
            calls.put(
                    "GetBinaryVariable",
                    () -> nobody.getBinaryVariable(GetBinaryVariableRequest.newBuilder()
                            .setExecutionId(executionId)
                            .setVariableName("bin")
                            .build()));
            calls.forEach((name, call) ->
                    assertThat(statusOf(call).getCode()).as(name).isEqualTo(Status.Code.PERMISSION_DENIED));

            // the refused calls changed nothing, and the permitted user still reads the variable
            var stored = env.engine
                    .getExternalTaskService()
                    .createExternalTaskQuery()
                    .singleResult();
            assertThat(stored.getWorkerId()).isEqualTo("w1");
            assertThat(stored.getRetries()).isNull();
            assertThat(env.blocking(TestEngine.WORKER_TOKEN)
                            .getBinaryVariable(GetBinaryVariableRequest.newBuilder()
                                    .setExecutionId(executionId)
                                    .setVariableName("bin")
                                    .build())
                            .getData()
                            .toByteArray())
                    .containsExactly(1, 2, 3);
        }
    }

    @Test
    void aUserWithoutPermissionsDoesNotSeeTheTasks() throws Exception {
        try (TestEngine env = TestEngine.start()) {
            env.startOrder(Map.of());
            try (FetchStream nobody = new FetchStream(env.async(TestEngine.NOBODY_TOKEN))) {
                nobody.send(FetchStream.request("w-nobody", "charge", 30_000, 1).build());
                Thread.sleep(700); // several poll intervals
                assertThat(nobody.events).isEmpty();
                assertThat(env.engine
                                .getExternalTaskService()
                                .createExternalTaskQuery()
                                .locked()
                                .count())
                        .isZero();
            }
            assertThat(lock(env, TestEngine.WORKER_TOKEN, "w1").getWorkerId()).isEqualTo("w1");
        }
    }

    @Test
    void theAuthenticationOfOneCallNeverLeaksIntoTheNextOneOnTheSameThread() throws Exception {
        // one thread runs every call: if nobody's identity stayed on it, the anonymous call would be refused too
        try (TestEngine env = TestEngine.start(p -> {
            p.setWorkerThreads(1);
            p.setAllowAnonymous(true);
        })) {
            env.startOrder(Map.of());
            LockedTask task = lock(env, TestEngine.WORKER_TOKEN, "w1");

            assertThat(statusOf(() -> env.blocking(TestEngine.NOBODY_TOKEN).complete(complete(task.getId())))
                            .getCode())
                    .isEqualTo(Status.Code.PERMISSION_DENIED);
            env.blocking(null).complete(complete(task.getId())); // anonymous: no authorization checks
            assertThat(env.engine
                            .getExternalTaskService()
                            .createExternalTaskQuery()
                            .count())
                    .isEqualTo(1); // the next task of the process, the first is done
        }
    }

    @Test
    void groupsAndTenantsOfTheUserComeFromTheEngineIdentityService() {
        try (TestEngine env = TestEngine.start()) {
            var identity = env.engine.getIdentityService();
            identity.saveTenant(identity.newTenant("t1"));
            identity.createTenantGroupMembership("t1", "workers");

            AuthenticatedUser worker = AuthenticatedUser.forUser(env.engine, "worker");

            assertThat(worker.groupIds()).containsExactly("workers");
            assertThat(worker.tenantIds()).containsExactly("t1");
            assertThat(AuthenticatedUser.forUser(env.engine, "nobody").tenantIds())
                    .isEmpty();
        }
    }

    @Test
    void theEnginesTenantCheckApplies() throws Exception {
        try (TestEngine env = TestEngine.start()) {
            var identity = env.engine.getIdentityService();
            identity.saveTenant(identity.newTenant("t1"));
            identity.createTenantUserMembership("t1", "worker");
            env.engine
                    .getRepositoryService()
                    .createDeployment()
                    .tenantId("t1")
                    .addClasspathResource("processes/charge-order.bpmn")
                    .deploy();
            env.engine
                    .getRuntimeService()
                    .createProcessInstanceByKey("charge-order")
                    .processDefinitionTenantId("t1")
                    .execute();
            // the grant of group workers is on every definition, nobody has none: the tenant decides for worker
            Authorization grant =
                    env.engine.getAuthorizationService().createNewAuthorization(Authorization.AUTH_TYPE_GRANT);
            grant.setUserId("nobody");
            grant.setResource(Resources.PROCESS_DEFINITION);
            grant.setResourceId(Authorization.ANY);
            grant.addPermission(Permissions.ALL);
            env.engine.getAuthorizationService().saveAuthorization(grant);

            try (FetchStream outsider = new FetchStream(env.async(TestEngine.NOBODY_TOKEN))) {
                outsider.send(
                        FetchStream.request("w-nobody", "charge", 30_000, 1).build());
                Thread.sleep(700);
                assertThat(outsider.events).isEmpty(); // permitted, but not a member of tenant t1
            }
            LockedTask task = lock(env, TestEngine.WORKER_TOKEN, "w1");
            assertThat(task.getTenantId()).isEqualTo("t1");
        }
    }

    @Test
    void customAuthenticatorsAreAskedFirstAndCanRefuse() throws Exception {
        List<String> asked = new java.util.concurrent.CopyOnWriteArrayList<>();
        GrpcAuthenticator header = request -> {
            asked.add("custom");
            String user =
                    request.headers().get(io.grpc.Metadata.Key.of("x-user", io.grpc.Metadata.ASCII_STRING_MARSHALLER));
            if (user == null) {
                return Optional.empty();
            }
            if (user.equals("intruder")) {
                throw new GrpcAuthenticationException("not welcome");
            }
            return Optional.of(new AuthenticatedUser(user, List.of("workers"), List.of()));
        };
        try (TestEngine env = TestEngine.start(p -> p.setAuthenticators(List.of(header)))) {
            env.startOrder(Map.of());
            var stub = io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.ExternalTaskServiceGrpc.newBlockingStub(
                    env.channel(null));
            io.grpc.Metadata member = new io.grpc.Metadata();
            member.put(io.grpc.Metadata.Key.of("x-user", io.grpc.Metadata.ASCII_STRING_MARSHALLER), "someone");
            io.grpc.Metadata intruder = new io.grpc.Metadata();
            intruder.put(io.grpc.Metadata.Key.of("x-user", io.grpc.Metadata.ASCII_STRING_MARSHALLER), "intruder");

            assertThat(statusOf(() -> stub.withInterceptors(
                                            io.grpc.stub.MetadataUtils.newAttachHeadersInterceptor(intruder))
                                    .complete(complete("x")))
                            .getDescription())
                    .isEqualTo("not welcome");
            // the custom authenticator knows someone, with the permissions of group workers
            assertThat(statusOf(() -> stub.withInterceptors(
                                            io.grpc.stub.MetadataUtils.newAttachHeadersInterceptor(member))
                                    .complete(complete("no-such-task")))
                            .getCode())
                    .isEqualTo(Status.Code.NOT_FOUND);
            // the built-in bearer token authenticator still works behind it
            assertThat(lock(env, TestEngine.WORKER_TOKEN, "w1").getTopicName()).isEqualTo("charge");
            assertThat(asked).isNotEmpty();
        }
    }

    @Test
    void anAuthenticatorThatFailsUnexpectedlyEndsTheCallWithInternal() {
        GrpcAuthenticator broken = request -> {
            throw new IllegalStateException("identity store down: marker-secret");
        };
        try (TestEngine env = TestEngine.start(p -> p.setAuthenticators(List.of(broken)))) {
            Status status = statusOf(() -> env.blocking(TestEngine.WORKER_TOKEN).complete(complete("x")));
            assertThat(status.getCode()).isEqualTo(Status.Code.INTERNAL);
            assertThat(status.getDescription()).doesNotContain("marker-secret");
        }
    }

    @Test
    void waitingForTasksNeverNeedsAThreadOrAConnectionPerRequest() throws Exception {
        // a pool of two connections and one worker thread serve 40 waiting requests, new tasks and completions
        try (TestEngine env = TestEngine.start(
                p -> {
                    p.setWorkerThreads(1);
                    p.setMaxPendingRequests(100);
                    p.setMaxPendingRequestsPerStream(10);
                    p.setPollIntervalMillis(60_000); // no poll round runs while the connections are sampled
                },
                cfg -> cfg.setJdbcMaxActiveConnections(2))) {
            List<FetchStream> streams = new java.util.ArrayList<>();
            for (int i = 0; i < 4; i++) {
                FetchStream stream = new FetchStream(env.async(TestEngine.WORKER_TOKEN));
                streams.add(stream);
                for (int r = 0; r < 10; r++) {
                    stream.send(
                            FetchStream.request("w" + i, "charge", 30_000, 1).build());
                }
            }
            await().untilAsserted(() -> assertThat(env.plugin.pendingRequests()).isEqualTo(40));
            var pool = (org.apache.ibatis.datasource.pooled.PooledDataSource)
                    env.engine.getProcessEngineConfiguration().getDataSource();
            // the immediate fetch of each request has returned its connection: zero, and it stays zero while
            // everything waits (a leak or a connection held per waiting request fails one of the samples)
            await().atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(pool.getPoolState().getActiveConnectionCount())
                            .isZero());
            for (int sample = 0; sample < 20; sample++) {
                assertThat(pool.getPoolState().getActiveConnectionCount()).isZero();
                Thread.sleep(50);
            }

            env.startOrder(Map.of());
            LockedTask task = null;
            for (FetchStream stream : streams) {
                Object event = stream.events.poll(2, java.util.concurrent.TimeUnit.SECONDS);
                if (event != null) {
                    task = ((io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.FetchAndLockResponse) event)
                            .getTasks(0);
                    break;
                }
            }
            assertThat(task).isNotNull();
            env.blocking(TestEngine.WORKER_TOKEN)
                    .complete(CompleteRequest.newBuilder()
                            .setId(task.getId())
                            .setWorkerId(task.getWorkerId())
                            .build());
            assertThat(env.plugin.pendingRequests()).isEqualTo(39);
            streams.forEach(FetchStream::close);
        }
    }
}
