/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting.internal.delegate;

import io.github.kthoms.operaton.plugin.scenariotesting.delegate.TaskDelegate;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.ProcessRunnerImpl;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.WaitstateExecutable;
import java.util.Date;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.task.DelegationState;
import org.operaton.bpm.engine.task.Task;

/**
 * @author Martin Schimak
 */
public abstract class AbstractTaskDelegate extends WaitstateExecutable<Task> implements TaskDelegate {

    public AbstractTaskDelegate(ProcessRunnerImpl runner, HistoricActivityInstance instance) {
        super(runner, instance);
    }

    public String getId() {
        return delegate.getId();
    }

    public String getName() {
        return delegate.getName();
    }

    public void setName(String name) {
        delegate.setName(name);
    }

    public String getDescription() {
        return delegate.getDescription();
    }

    public void setDescription(String description) {
        delegate.setDescription(description);
    }

    public int getPriority() {
        return delegate.getPriority();
    }

    public void setPriority(int priority) {
        delegate.setPriority(priority);
    }

    public String getOwner() {
        return delegate.getOwner();
    }

    public void setOwner(String owner) {
        delegate.setOwner(owner);
    }

    public String getAssignee() {
        return delegate.getAssignee();
    }

    public void setAssignee(String assignee) {
        delegate.setAssignee(assignee);
    }

    public DelegationState getDelegationState() {
        return delegate.getDelegationState();
    }

    public void setDelegationState(DelegationState delegationState) {
        delegate.setDelegationState(delegationState);
    }

    public String getProcessInstanceId() {
        return delegate.getProcessInstanceId();
    }

    public String getProcessDefinitionId() {
        return delegate.getProcessDefinitionId();
    }

    public String getCaseInstanceId() {
        return delegate.getCaseInstanceId();
    }

    public void setCaseInstanceId(String caseInstanceId) {
        delegate.setCaseInstanceId(caseInstanceId);
    }

    public String getCaseExecutionId() {
        return delegate.getCaseExecutionId();
    }

    public String getCaseDefinitionId() {
        return delegate.getCaseDefinitionId();
    }

    public Date getCreateTime() {
        return delegate.getCreateTime();
    }

    public String getTaskDefinitionKey() {
        return delegate.getTaskDefinitionKey();
    }

    public Date getDueDate() {
        return delegate.getDueDate();
    }

    public void setDueDate(Date dueDate) {
        delegate.setDueDate(dueDate);
    }

    public Date getFollowUpDate() {
        return delegate.getFollowUpDate();
    }

    public void setFollowUpDate(Date dueDate) {
        delegate.setFollowUpDate(dueDate);
    }

    public void delegate(String userId) {
        delegate.delegate(userId);
    }

    public String getParentTaskId() {
        return delegate.getParentTaskId();
    }

    public void setParentTaskId(String parentTaskId) {
        delegate.setParentTaskId(parentTaskId);
    }

    public boolean isSuspended() {
        return delegate.isSuspended();
    }

    public String getFormKey() {
        return delegate.getFormKey();
    }

    public String getTenantId() {
        return delegate.getTenantId();
    }

    public void setTenantId(String tenantId) {
        delegate.setTenantId(tenantId);
    }

    public boolean hasComment() {
        return delegate.hasComment();
    }

    public boolean hasAttachment() {
        return delegate.hasAttachment();
    }

    public String getTaskState() {
        return delegate.getTaskState();
    }

    public void setTaskState(String taskState) {
        delegate.setTaskState(taskState);
    }

    public Date getLastUpdated() {
        return delegate.getLastUpdated();
    }

    public org.operaton.bpm.engine.form.OperatonFormRef getOperatonFormRef() {
        return delegate.getOperatonFormRef();
    }
}
