// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Ported from https://github.com/cibseven/cibseven (Apache-2.0), tag v2.2.0 (method bodies).
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH and CIB seven contributors; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.engine.test;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.NotImplemented;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.TestSupport;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import org.finos.fluxnova.bpm.engine.AuthorizationService;
import org.finos.fluxnova.bpm.engine.CaseService;
import org.finos.fluxnova.bpm.engine.DecisionService;
import org.finos.fluxnova.bpm.engine.ExternalTaskService;
import org.finos.fluxnova.bpm.engine.FilterService;
import org.finos.fluxnova.bpm.engine.FormService;
import org.finos.fluxnova.bpm.engine.HistoryService;
import org.finos.fluxnova.bpm.engine.IdentityService;
import org.finos.fluxnova.bpm.engine.ManagementService;
import org.finos.fluxnova.bpm.engine.ProcessEngine;
import org.finos.fluxnova.bpm.engine.ProcessEngineServices;
import org.finos.fluxnova.bpm.engine.RepositoryService;
import org.finos.fluxnova.bpm.engine.RuntimeService;
import org.finos.fluxnova.bpm.engine.TaskService;
import org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.finos.fluxnova.bpm.engine.impl.util.ClockUtil;
import org.finos.fluxnova.bpm.engine.repository.Deployment;
import org.junit.rules.TestWatcher;
import org.junit.runner.Description;
import org.junit.runners.model.Statement;

/**
 * Fluxnova 7's JUnit 4 rule for process tests, over an Operaton engine: it looks up or builds the engine (an Operaton
 * engine configuration in {@code camunda.cfg.xml}, or the engine it is given, the bridge plugin added when missing),
 * deploys the {@link org.finos.fluxnova.bpm.engine.test.Deployment} of the test, and deletes it, resets the clock and
 * the id generator after it. JUnit 4 is an optional dependency of the bridge: this class is only loaded by tests that
 * use it.
 *
 * <p>Not backed: {@code RequiredHistoryLevel} and {@code RequiredDatabase} (the annotations do not exist in the
 * bridge), {@code setHistoricDataService} and the {@code protected} extension points of the original.
 */
public class ProcessEngineRule extends TestWatcher implements ProcessEngineServices {
    protected String configurationResource;
    /** Declared as in Camunda 7.24 (its constructor sets it); the bridge reads {@code configurationResource} only. */
    protected String configurationResourceCompat;

    protected String deploymentId;
    protected List<String> additionalDeployments = new ArrayList<>();
    protected boolean ensureCleanAfterTest;
    protected ProcessEngine processEngine;
    protected ProcessEngineConfigurationImpl processEngineConfiguration;
    protected RepositoryService repositoryService;
    protected RuntimeService runtimeService;
    protected TaskService taskService;
    protected HistoryService historyService;
    protected IdentityService identityService;
    protected ManagementService managementService;
    protected FormService formService;
    protected FilterService filterService;
    protected AuthorizationService authorizationService;
    protected CaseService caseService;
    protected ExternalTaskService externalTaskService;
    protected DecisionService decisionService;

    public ProcessEngineRule() {
        this(TestSupport.DEFAULT_CONFIGURATION_RESOURCE);
    }

    public ProcessEngineRule(boolean ensureCleanAfterTest) {
        this();
        this.ensureCleanAfterTest = ensureCleanAfterTest;
    }

    public ProcessEngineRule(String configurationResource) {
        this.configurationResource = Objects.requireNonNull(configurationResource, "configurationResource");
    }

    public ProcessEngineRule(String configurationResource, boolean ensureCleanAfterTest) {
        this(configurationResource);
        this.ensureCleanAfterTest = ensureCleanAfterTest;
    }

    public ProcessEngineRule(ProcessEngine processEngine) {
        this.processEngine = Objects.requireNonNull(processEngine, "processEngine");
    }

    public ProcessEngineRule(ProcessEngine processEngine, boolean ensureCleanAfterTest) {
        this(processEngine);
        this.ensureCleanAfterTest = ensureCleanAfterTest;
    }

    @Override
    public Statement apply(Statement base, Description description) {
        if (processEngine == null) {
            initializeProcessEngine();
        }
        initializeServices();
        return super.apply(base, description);
    }

    @Override
    public void starting(Description description) {
        String methodName = description.getMethodName();
        if (methodName != null) {
            // cut off the variant suffix "[variant name]" of a parameterized test
            int variant = methodName.indexOf('[');
            methodName = variant < 0 ? methodName : methodName.substring(0, variant);
        }
        deploymentId = TestSupport.deploy(
                operaton(),
                description.getTestClass(),
                methodName,
                description.getAnnotation(org.finos.fluxnova.bpm.engine.test.Deployment.class));
    }

    @Override
    public void finished(Description description) {
        org.operaton.bpm.engine.ProcessEngine engine = operaton();
        try {
            engine.getIdentityService().clearAuthentication();
            engine.getProcessEngineConfiguration().setTenantCheckEnabled(true);
        } finally {
            try {
                TestSupport.finish(engine, deploymentId, additionalDeployments, ensureCleanAfterTest);
            } finally {
                clearServiceReferences();
            }
        }
    }

    protected void initializeProcessEngine() {
        processEngine = Bridge.toForeign(TestSupport.engine(configurationResource), ProcessEngine.class);
    }

    protected void initializeServices() {
        TestSupport.Services services = TestSupport.services(processEngine);
        processEngineConfiguration = services.configuration();
        repositoryService = services.repository();
        runtimeService = services.runtime();
        taskService = services.task();
        historyService = services.history();
        identityService = services.identity();
        managementService = services.management();
        formService = services.form();
        authorizationService = services.authorization();
        caseService = services.caseService();
        filterService = services.filter();
        externalTaskService = services.externalTask();
        decisionService = services.decision();
    }

    protected void clearServiceReferences() {
        processEngineConfiguration = null;
        repositoryService = null;
        runtimeService = null;
        taskService = null;
        formService = null;
        historyService = null;
        identityService = null;
        managementService = null;
        authorizationService = null;
        caseService = null;
        filterService = null;
        externalTaskService = null;
        decisionService = null;
    }

    private org.operaton.bpm.engine.ProcessEngine operaton() {
        return Bridge.toOperaton(processEngine, org.operaton.bpm.engine.ProcessEngine.class);
    }

    public void setCurrentTime(Date currentTime) {
        ClockUtil.setCurrentTime(currentTime);
    }

    public String getConfigurationResource() {
        return configurationResource;
    }

    public void setConfigurationResource(String configurationResource) {
        this.configurationResource = configurationResource;
    }

    public ProcessEngine getProcessEngine() {
        return processEngine;
    }

    public void setProcessEngine(ProcessEngine processEngine) {
        this.processEngine = processEngine;
    }

    public ProcessEngineConfigurationImpl getProcessEngineConfiguration() {
        return processEngineConfiguration;
    }

    public void setProcessEngineConfiguration(ProcessEngineConfigurationImpl processEngineConfiguration) {
        this.processEngineConfiguration = processEngineConfiguration;
    }

    @Override
    public RepositoryService getRepositoryService() {
        return repositoryService;
    }

    public void setRepositoryService(RepositoryService repositoryService) {
        this.repositoryService = repositoryService;
    }

    @Override
    public RuntimeService getRuntimeService() {
        return runtimeService;
    }

    public void setRuntimeService(RuntimeService runtimeService) {
        this.runtimeService = runtimeService;
    }

    @Override
    public TaskService getTaskService() {
        return taskService;
    }

    public void setTaskService(TaskService taskService) {
        this.taskService = taskService;
    }

    @Override
    public HistoryService getHistoryService() {
        return historyService;
    }

    public void setHistoryService(HistoryService historyService) {
        this.historyService = historyService;
    }

    public void setHistoricDataService(HistoryService historicDataService) {
        throw NotImplemented.of(ProcessEngineRule.class, "setHistoricDataService");
    }

    @Override
    public IdentityService getIdentityService() {
        return identityService;
    }

    public void setIdentityService(IdentityService identityService) {
        this.identityService = identityService;
    }

    @Override
    public ManagementService getManagementService() {
        return managementService;
    }

    public void setManagementService(ManagementService managementService) {
        this.managementService = managementService;
    }

    @Override
    public AuthorizationService getAuthorizationService() {
        return authorizationService;
    }

    public void setAuthorizationService(AuthorizationService authorizationService) {
        this.authorizationService = authorizationService;
    }

    @Override
    public CaseService getCaseService() {
        return caseService;
    }

    public void setCaseService(CaseService caseService) {
        this.caseService = caseService;
    }

    @Override
    public FormService getFormService() {
        return formService;
    }

    public void setFormService(FormService formService) {
        this.formService = formService;
    }

    @Override
    public FilterService getFilterService() {
        return filterService;
    }

    public void setFilterService(FilterService filterService) {
        this.filterService = filterService;
    }

    @Override
    public ExternalTaskService getExternalTaskService() {
        return externalTaskService;
    }

    public void setExternalTaskService(ExternalTaskService externalTaskService) {
        this.externalTaskService = externalTaskService;
    }

    @Override
    public DecisionService getDecisionService() {
        return decisionService;
    }

    public void setDecisionService(DecisionService decisionService) {
        this.decisionService = decisionService;
    }

    /** Deletes the deployment after the test, as the rule does its own. */
    public void manageDeployment(Deployment deployment) {
        additionalDeployments.add(deployment.getId());
    }
}
