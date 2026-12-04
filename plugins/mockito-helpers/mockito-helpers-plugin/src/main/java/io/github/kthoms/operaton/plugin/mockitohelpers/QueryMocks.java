/*
 * Ported from https://github.com/camunda-community-hub/camunda-platform-7-mockito (Apache-2.0)
 * Original authors: Jan Galinski, Holisticon AG, and the camunda-platform-7-mockito contributors
 * Modifications Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.plugin.mockitohelpers;

import io.github.kthoms.operaton.plugin.mockitohelpers.query.AuthorizationQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.BatchQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.BatchStatisticsQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.CaseDefinitionQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.CaseExecutionQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.CaseInstanceQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.DecisionDefinitionQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.DeploymentQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.DeploymentStatisticsQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.EventSubscriptionQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.ExecutionQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.ExternalTaskQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.FilterQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.GroupQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.HistoricActivityInstanceQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.HistoricBatchQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.HistoricCaseActivityInstanceQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.HistoricCaseInstanceQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.HistoricDecisionInstanceQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.HistoricDetailQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.HistoricIdentityLinkLogQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.HistoricIncidentQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.HistoricJobLogQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.HistoricProcessInstanceQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.HistoricTaskInstanceQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.HistoricVariableInstanceQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.IncidentQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.JobDefinitionQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.JobQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.ProcessDefinitionQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.ProcessDefinitionStatisticsQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.ProcessInstanceQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.TaskQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.TenantQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.UserOperationLogQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.UserQueryMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.query.VariableInstanceQueryMock;
import org.operaton.bpm.engine.AuthorizationService;
import org.operaton.bpm.engine.CaseService;
import org.operaton.bpm.engine.ExternalTaskService;
import org.operaton.bpm.engine.FilterService;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.RepositoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;

/**
 * Mocks the fluent queries of Operaton's services: after {@code mockTaskQuery(taskService)} every call of
 * {@code taskService.createTaskQuery()} returns the query mock, whose fluent methods return itself and whose
 * {@code list()}, {@code singleResult()}, {@code count()} and {@code listPage()} return what you stub.
 */
public final class QueryMocks {

    private QueryMocks() {}

    /**
     * Mocks the BatchQuery of the service.
     *
     * @param serviceMock a Mockito mock of the ManagementService
     * @return the query mock
     */
    public static BatchQueryMock mockBatchQuery(ManagementService serviceMock) {
        return new BatchQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the AuthorizationQuery of the service.
     *
     * @param serviceMock a Mockito mock of the AuthorizationService
     * @return the query mock
     */
    public static AuthorizationQueryMock mockAuthorizationQuery(AuthorizationService serviceMock) {
        return new AuthorizationQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the BatchStatisticsQuery of the service.
     *
     * @param serviceMock a Mockito mock of the ManagementService
     * @return the query mock
     */
    public static BatchStatisticsQueryMock mockBatchStatisticsQuery(ManagementService serviceMock) {
        return new BatchStatisticsQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the CaseInstanceQuery of the service.
     *
     * @param serviceMock a Mockito mock of the CaseService
     * @return the query mock
     */
    public static CaseInstanceQueryMock mockCaseInstanceQuery(CaseService serviceMock) {
        return new CaseInstanceQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the EventSubscriptionQuery of the service.
     *
     * @param serviceMock a Mockito mock of the RuntimeService
     * @return the query mock
     */
    public static EventSubscriptionQueryMock mockEventSubscriptionQuery(RuntimeService serviceMock) {
        return new EventSubscriptionQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the GroupQuery of the service.
     *
     * @param serviceMock a Mockito mock of the IdentityService
     * @return the query mock
     */
    public static GroupQueryMock mockGroupQuery(IdentityService serviceMock) {
        return new GroupQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the HistoricCaseActivityInstanceQuery of the service.
     *
     * @param serviceMock a Mockito mock of the HistoryService
     * @return the query mock
     */
    public static HistoricCaseActivityInstanceQueryMock mockHistoricCaseActivityInstanceQuery(
            HistoryService serviceMock) {
        return new HistoricCaseActivityInstanceQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the CaseExecutionQuery of the service.
     *
     * @param serviceMock a Mockito mock of the CaseService
     * @return the query mock
     */
    public static CaseExecutionQueryMock mockCaseExecutionQuery(CaseService serviceMock) {
        return new CaseExecutionQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the CaseDefinitionQuery of the service.
     *
     * @param serviceMock a Mockito mock of the RepositoryService
     * @return the query mock
     */
    public static CaseDefinitionQueryMock mockCaseDefinitionQuery(RepositoryService serviceMock) {
        return new CaseDefinitionQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the DecisionDefinitionQuery of the service.
     *
     * @param serviceMock a Mockito mock of the RepositoryService
     * @return the query mock
     */
    public static DecisionDefinitionQueryMock mockDecisionDefinitionQuery(RepositoryService serviceMock) {
        return new DecisionDefinitionQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the HistoricIdentityLinkLogQuery of the service.
     *
     * @param serviceMock a Mockito mock of the HistoryService
     * @return the query mock
     */
    public static HistoricIdentityLinkLogQueryMock mockHistoricIdentityLinkLogQuery(HistoryService serviceMock) {
        return new HistoricIdentityLinkLogQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the DeploymentStatisticsQuery of the service.
     *
     * @param serviceMock a Mockito mock of the ManagementService
     * @return the query mock
     */
    public static DeploymentStatisticsQueryMock mockDeploymentStatisticsQuery(ManagementService serviceMock) {
        return new DeploymentStatisticsQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the ExecutionQuery of the service.
     *
     * @param serviceMock a Mockito mock of the RuntimeService
     * @return the query mock
     */
    public static ExecutionQueryMock mockExecutionQuery(RuntimeService serviceMock) {
        return new ExecutionQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the DeploymentQuery of the service.
     *
     * @param serviceMock a Mockito mock of the RepositoryService
     * @return the query mock
     */
    public static DeploymentQueryMock mockDeploymentQuery(RepositoryService serviceMock) {
        return new DeploymentQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the FilterQuery of the service.
     *
     * @param serviceMock a Mockito mock of the FilterService
     * @return the query mock
     */
    public static FilterQueryMock mockFilterQuery(FilterService serviceMock) {
        return new FilterQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the HistoricActivityInstanceQuery of the service.
     *
     * @param serviceMock a Mockito mock of the HistoryService
     * @return the query mock
     */
    public static HistoricActivityInstanceQueryMock mockHistoricActivityInstanceQuery(HistoryService serviceMock) {
        return new HistoricActivityInstanceQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the HistoricTaskInstanceQuery of the service.
     *
     * @param serviceMock a Mockito mock of the HistoryService
     * @return the query mock
     */
    public static HistoricTaskInstanceQueryMock mockHistoricTaskInstanceQuery(HistoryService serviceMock) {
        return new HistoricTaskInstanceQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the HistoricBatchQuery of the service.
     *
     * @param serviceMock a Mockito mock of the HistoryService
     * @return the query mock
     */
    public static HistoricBatchQueryMock mockHistoricBatchQuery(HistoryService serviceMock) {
        return new HistoricBatchQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the JobQuery of the service.
     *
     * @param serviceMock a Mockito mock of the ManagementService
     * @return the query mock
     */
    public static JobQueryMock mockJobQuery(ManagementService serviceMock) {
        return new JobQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the HistoricDetailQuery of the service.
     *
     * @param serviceMock a Mockito mock of the HistoryService
     * @return the query mock
     */
    public static HistoricDetailQueryMock mockHistoricDetailQuery(HistoryService serviceMock) {
        return new HistoricDetailQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the HistoricCaseInstanceQuery of the service.
     *
     * @param serviceMock a Mockito mock of the HistoryService
     * @return the query mock
     */
    public static HistoricCaseInstanceQueryMock mockHistoricCaseInstanceQuery(HistoryService serviceMock) {
        return new HistoricCaseInstanceQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the TaskQuery of the service.
     *
     * @param serviceMock a Mockito mock of the TaskService
     * @return the query mock
     */
    public static TaskQueryMock mockTaskQuery(TaskService serviceMock) {
        return new TaskQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the HistoricIncidentQuery of the service.
     *
     * @param serviceMock a Mockito mock of the HistoryService
     * @return the query mock
     */
    public static HistoricIncidentQueryMock mockHistoricIncidentQuery(HistoryService serviceMock) {
        return new HistoricIncidentQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the HistoricProcessInstanceQuery of the service.
     *
     * @param serviceMock a Mockito mock of the HistoryService
     * @return the query mock
     */
    public static HistoricProcessInstanceQueryMock mockHistoricProcessInstanceQuery(HistoryService serviceMock) {
        return new HistoricProcessInstanceQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the VariableInstanceQuery of the service.
     *
     * @param serviceMock a Mockito mock of the RuntimeService
     * @return the query mock
     */
    public static VariableInstanceQueryMock mockVariableInstanceQuery(RuntimeService serviceMock) {
        return new VariableInstanceQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the HistoricVariableInstanceQuery of the service.
     *
     * @param serviceMock a Mockito mock of the HistoryService
     * @return the query mock
     */
    public static HistoricVariableInstanceQueryMock mockHistoricVariableInstanceQuery(HistoryService serviceMock) {
        return new HistoricVariableInstanceQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the JobDefinitionQuery of the service.
     *
     * @param serviceMock a Mockito mock of the ManagementService
     * @return the query mock
     */
    public static JobDefinitionQueryMock mockJobDefinitionQuery(ManagementService serviceMock) {
        return new JobDefinitionQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the ProcessDefinitionQuery of the service.
     *
     * @param serviceMock a Mockito mock of the RepositoryService
     * @return the query mock
     */
    public static ProcessDefinitionQueryMock mockProcessDefinitionQuery(RepositoryService serviceMock) {
        return new ProcessDefinitionQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the ProcessInstanceQuery of the service.
     *
     * @param serviceMock a Mockito mock of the RuntimeService
     * @return the query mock
     */
    public static ProcessInstanceQueryMock mockProcessInstanceQuery(RuntimeService serviceMock) {
        return new ProcessInstanceQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the TenantQuery of the service.
     *
     * @param serviceMock a Mockito mock of the IdentityService
     * @return the query mock
     */
    public static TenantQueryMock mockTenantQuery(IdentityService serviceMock) {
        return new TenantQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the HistoricDecisionInstanceQuery of the service.
     *
     * @param serviceMock a Mockito mock of the HistoryService
     * @return the query mock
     */
    public static HistoricDecisionInstanceQueryMock mockHistoricDecisionInstanceQuery(HistoryService serviceMock) {
        return new HistoricDecisionInstanceQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the UserQuery of the service.
     *
     * @param serviceMock a Mockito mock of the IdentityService
     * @return the query mock
     */
    public static UserQueryMock mockUserQuery(IdentityService serviceMock) {
        return new UserQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the HistoricJobLogQuery of the service.
     *
     * @param serviceMock a Mockito mock of the HistoryService
     * @return the query mock
     */
    public static HistoricJobLogQueryMock mockHistoricJobLogQuery(HistoryService serviceMock) {
        return new HistoricJobLogQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the IncidentQuery of the service.
     *
     * @param serviceMock a Mockito mock of the RuntimeService
     * @return the query mock
     */
    public static IncidentQueryMock mockIncidentQuery(RuntimeService serviceMock) {
        return new IncidentQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the ProcessDefinitionStatisticsQuery of the service.
     *
     * @param serviceMock a Mockito mock of the ManagementService
     * @return the query mock
     */
    public static ProcessDefinitionStatisticsQueryMock mockProcessDefinitionStatisticsQuery(
            ManagementService serviceMock) {
        return new ProcessDefinitionStatisticsQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the ExternalTaskQuery of the service.
     *
     * @param serviceMock a Mockito mock of the ExternalTaskService
     * @return the query mock
     */
    public static ExternalTaskQueryMock mockExternalTaskQuery(ExternalTaskService serviceMock) {
        return new ExternalTaskQueryMock().forService(serviceMock);
    }

    /**
     * Mocks the UserOperationLogQuery of the service.
     *
     * @param serviceMock a Mockito mock of the HistoryService
     * @return the query mock
     */
    public static UserOperationLogQueryMock mockUserOperationLogQuery(HistoryService serviceMock) {
        return new UserOperationLogQueryMock().forService(serviceMock);
    }
}
