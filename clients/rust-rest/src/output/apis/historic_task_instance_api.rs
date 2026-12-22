// Copyright 2026 the Operaton Extensions contributors
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.


use reqwest;
use serde::{Deserialize, Serialize, de::Error as _};
use crate::{apis::ResponseContent, models};
use super::{Error, configuration, ContentType};


/// struct for typed errors of method [`get_historic_task_instance_report`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricTaskInstanceReportError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_task_instances`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricTaskInstancesError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_task_instances_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricTaskInstancesCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_historic_task_instances`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryHistoricTaskInstancesError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_historic_task_instances_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryHistoricTaskInstancesCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Retrieves a report of completed tasks. When the report type is set to `count`, the report contains a list of completed task counts where an entry contains the task name, the definition key of the task, the process definition id, the process definition key, the process definition name and the count of how many tasks were completed for the specified key in a given period. When the report type is set to `duration`, the report contains a minimum, maximum and average duration value of all completed task instances in a given period.
pub async fn get_historic_task_instance_report(configuration: &configuration::Configuration, report_type: Option<&str>, period_unit: Option<&str>, completed_before: Option<chrono::DateTime<chrono::FixedOffset>>, completed_after: Option<chrono::DateTime<chrono::FixedOffset>>, group_by: Option<&str>) -> Result<Vec<models::HistoricTaskInstanceReportResultDto>, Error<GetHistoricTaskInstanceReportError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_report_type = report_type;
    let p_query_period_unit = period_unit;
    let p_query_completed_before = completed_before;
    let p_query_completed_after = completed_after;
    let p_query_group_by = group_by;

    let uri_str = format!("{}/history/task/report", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_report_type {
        req_builder = req_builder.query(&[("reportType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_period_unit {
        req_builder = req_builder.query(&[("periodUnit", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_completed_before {
        req_builder = req_builder.query(&[("completedBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_completed_after {
        req_builder = req_builder.query(&[("completedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_group_by {
        req_builder = req_builder.query(&[("groupBy", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => serde_json::from_str(&content).map_err(|e| Error::unreadable(status, &url, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricTaskInstanceReportResultDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricTaskInstanceReportResultDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetHistoricTaskInstanceReportError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for historic tasks that fulfill the given parameters. The size of the result set can be retrieved by using the [Get Task Count](#tag/Historic-Task-Instance/operation/getHistoricTaskInstancesCount) method.
pub async fn get_historic_task_instances(configuration: &configuration::Configuration, task_id: Option<&str>, task_parent_task_id: Option<&str>, process_instance_id: Option<&str>, root_process_instance_id: Option<&str>, process_instance_business_key: Option<&str>, process_instance_business_key_in: Option<&str>, process_instance_business_key_like: Option<&str>, execution_id: Option<&str>, process_definition_id: Option<&str>, process_definition_key: Option<&str>, process_definition_name: Option<&str>, case_instance_id: Option<&str>, case_execution_id: Option<&str>, case_definition_id: Option<&str>, case_definition_key: Option<&str>, case_definition_name: Option<&str>, activity_instance_id_in: Option<&str>, task_name: Option<&str>, task_name_like: Option<&str>, task_description: Option<&str>, task_description_like: Option<&str>, task_definition_key: Option<&str>, task_definition_key_in: Option<&str>, task_delete_reason: Option<&str>, task_delete_reason_like: Option<&str>, task_assignee: Option<&str>, task_assignee_like: Option<&str>, task_owner: Option<&str>, task_owner_like: Option<&str>, task_priority: Option<i32>, assigned: Option<bool>, unassigned: Option<bool>, finished: Option<bool>, unfinished: Option<bool>, process_finished: Option<bool>, process_unfinished: Option<bool>, task_due_date: Option<chrono::DateTime<chrono::FixedOffset>>, task_due_date_before: Option<chrono::DateTime<chrono::FixedOffset>>, task_due_date_after: Option<chrono::DateTime<chrono::FixedOffset>>, without_task_due_date: Option<bool>, task_follow_up_date: Option<chrono::DateTime<chrono::FixedOffset>>, task_follow_up_date_before: Option<chrono::DateTime<chrono::FixedOffset>>, task_follow_up_date_after: Option<chrono::DateTime<chrono::FixedOffset>>, started_before: Option<chrono::DateTime<chrono::FixedOffset>>, started_after: Option<chrono::DateTime<chrono::FixedOffset>>, finished_before: Option<chrono::DateTime<chrono::FixedOffset>>, finished_after: Option<chrono::DateTime<chrono::FixedOffset>>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, task_variables: Option<&str>, process_variables: Option<&str>, variable_names_ignore_case: Option<bool>, variable_values_ignore_case: Option<bool>, task_involved_user: Option<&str>, task_involved_group: Option<&str>, task_had_candidate_user: Option<&str>, task_had_candidate_group: Option<&str>, with_candidate_groups: Option<bool>, without_candidate_groups: Option<bool>, sort_by: Option<&str>, sort_order: Option<&str>, first_result: Option<i32>, max_results: Option<i32>) -> Result<Vec<models::HistoricTaskInstanceDto>, Error<GetHistoricTaskInstancesError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_task_id = task_id;
    let p_query_task_parent_task_id = task_parent_task_id;
    let p_query_process_instance_id = process_instance_id;
    let p_query_root_process_instance_id = root_process_instance_id;
    let p_query_process_instance_business_key = process_instance_business_key;
    let p_query_process_instance_business_key_in = process_instance_business_key_in;
    let p_query_process_instance_business_key_like = process_instance_business_key_like;
    let p_query_execution_id = execution_id;
    let p_query_process_definition_id = process_definition_id;
    let p_query_process_definition_key = process_definition_key;
    let p_query_process_definition_name = process_definition_name;
    let p_query_case_instance_id = case_instance_id;
    let p_query_case_execution_id = case_execution_id;
    let p_query_case_definition_id = case_definition_id;
    let p_query_case_definition_key = case_definition_key;
    let p_query_case_definition_name = case_definition_name;
    let p_query_activity_instance_id_in = activity_instance_id_in;
    let p_query_task_name = task_name;
    let p_query_task_name_like = task_name_like;
    let p_query_task_description = task_description;
    let p_query_task_description_like = task_description_like;
    let p_query_task_definition_key = task_definition_key;
    let p_query_task_definition_key_in = task_definition_key_in;
    let p_query_task_delete_reason = task_delete_reason;
    let p_query_task_delete_reason_like = task_delete_reason_like;
    let p_query_task_assignee = task_assignee;
    let p_query_task_assignee_like = task_assignee_like;
    let p_query_task_owner = task_owner;
    let p_query_task_owner_like = task_owner_like;
    let p_query_task_priority = task_priority;
    let p_query_assigned = assigned;
    let p_query_unassigned = unassigned;
    let p_query_finished = finished;
    let p_query_unfinished = unfinished;
    let p_query_process_finished = process_finished;
    let p_query_process_unfinished = process_unfinished;
    let p_query_task_due_date = task_due_date;
    let p_query_task_due_date_before = task_due_date_before;
    let p_query_task_due_date_after = task_due_date_after;
    let p_query_without_task_due_date = without_task_due_date;
    let p_query_task_follow_up_date = task_follow_up_date;
    let p_query_task_follow_up_date_before = task_follow_up_date_before;
    let p_query_task_follow_up_date_after = task_follow_up_date_after;
    let p_query_started_before = started_before;
    let p_query_started_after = started_after;
    let p_query_finished_before = finished_before;
    let p_query_finished_after = finished_after;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_task_variables = task_variables;
    let p_query_process_variables = process_variables;
    let p_query_variable_names_ignore_case = variable_names_ignore_case;
    let p_query_variable_values_ignore_case = variable_values_ignore_case;
    let p_query_task_involved_user = task_involved_user;
    let p_query_task_involved_group = task_involved_group;
    let p_query_task_had_candidate_user = task_had_candidate_user;
    let p_query_task_had_candidate_group = task_had_candidate_group;
    let p_query_with_candidate_groups = with_candidate_groups;
    let p_query_without_candidate_groups = without_candidate_groups;
    let p_query_sort_by = sort_by;
    let p_query_sort_order = sort_order;
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;

    let uri_str = format!("{}/history/task", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_task_id {
        req_builder = req_builder.query(&[("taskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_parent_task_id {
        req_builder = req_builder.query(&[("taskParentTaskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_root_process_instance_id {
        req_builder = req_builder.query(&[("rootProcessInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_business_key {
        req_builder = req_builder.query(&[("processInstanceBusinessKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_business_key_in {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_business_key_like {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_name {
        req_builder = req_builder.query(&[("processDefinitionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_execution_id {
        req_builder = req_builder.query(&[("caseExecutionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_definition_id {
        req_builder = req_builder.query(&[("caseDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_definition_key {
        req_builder = req_builder.query(&[("caseDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_definition_name {
        req_builder = req_builder.query(&[("caseDefinitionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_activity_instance_id_in {
        req_builder = req_builder.query(&[("activityInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_name {
        req_builder = req_builder.query(&[("taskName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_name_like {
        req_builder = req_builder.query(&[("taskNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_description {
        req_builder = req_builder.query(&[("taskDescription", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_description_like {
        req_builder = req_builder.query(&[("taskDescriptionLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_definition_key {
        req_builder = req_builder.query(&[("taskDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_definition_key_in {
        req_builder = req_builder.query(&[("taskDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_delete_reason {
        req_builder = req_builder.query(&[("taskDeleteReason", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_delete_reason_like {
        req_builder = req_builder.query(&[("taskDeleteReasonLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_assignee {
        req_builder = req_builder.query(&[("taskAssignee", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_assignee_like {
        req_builder = req_builder.query(&[("taskAssigneeLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_owner {
        req_builder = req_builder.query(&[("taskOwner", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_owner_like {
        req_builder = req_builder.query(&[("taskOwnerLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_priority {
        req_builder = req_builder.query(&[("taskPriority", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_assigned {
        req_builder = req_builder.query(&[("assigned", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_unassigned {
        req_builder = req_builder.query(&[("unassigned", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_finished {
        req_builder = req_builder.query(&[("finished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_unfinished {
        req_builder = req_builder.query(&[("unfinished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_finished {
        req_builder = req_builder.query(&[("processFinished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_unfinished {
        req_builder = req_builder.query(&[("processUnfinished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_due_date {
        req_builder = req_builder.query(&[("taskDueDate", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_task_due_date_before {
        req_builder = req_builder.query(&[("taskDueDateBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_task_due_date_after {
        req_builder = req_builder.query(&[("taskDueDateAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_without_task_due_date {
        req_builder = req_builder.query(&[("withoutTaskDueDate", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_follow_up_date {
        req_builder = req_builder.query(&[("taskFollowUpDate", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_task_follow_up_date_before {
        req_builder = req_builder.query(&[("taskFollowUpDateBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_task_follow_up_date_after {
        req_builder = req_builder.query(&[("taskFollowUpDateAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_started_before {
        req_builder = req_builder.query(&[("startedBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_started_after {
        req_builder = req_builder.query(&[("startedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_finished_before {
        req_builder = req_builder.query(&[("finishedBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_finished_after {
        req_builder = req_builder.query(&[("finishedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_variables {
        req_builder = req_builder.query(&[("taskVariables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_variables {
        req_builder = req_builder.query(&[("processVariables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_names_ignore_case {
        req_builder = req_builder.query(&[("variableNamesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_values_ignore_case {
        req_builder = req_builder.query(&[("variableValuesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_involved_user {
        req_builder = req_builder.query(&[("taskInvolvedUser", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_involved_group {
        req_builder = req_builder.query(&[("taskInvolvedGroup", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_had_candidate_user {
        req_builder = req_builder.query(&[("taskHadCandidateUser", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_had_candidate_group {
        req_builder = req_builder.query(&[("taskHadCandidateGroup", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_candidate_groups {
        req_builder = req_builder.query(&[("withCandidateGroups", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_candidate_groups {
        req_builder = req_builder.query(&[("withoutCandidateGroups", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_sort_by {
        req_builder = req_builder.query(&[("sortBy", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_sort_order {
        req_builder = req_builder.query(&[("sortOrder", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_first_result {
        req_builder = req_builder.query(&[("firstResult", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_max_results {
        req_builder = req_builder.query(&[("maxResults", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => serde_json::from_str(&content).map_err(|e| Error::unreadable(status, &url, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricTaskInstanceDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricTaskInstanceDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetHistoricTaskInstancesError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for the number of historic tasks that fulfill the given parameters. Takes the same parameters as the [Get Tasks (Historic)](#tag/Historic-Task-Instance/operation/getHistoricTaskInstances) method.
pub async fn get_historic_task_instances_count(configuration: &configuration::Configuration, task_id: Option<&str>, task_parent_task_id: Option<&str>, process_instance_id: Option<&str>, root_process_instance_id: Option<&str>, process_instance_business_key: Option<&str>, process_instance_business_key_in: Option<&str>, process_instance_business_key_like: Option<&str>, execution_id: Option<&str>, process_definition_id: Option<&str>, process_definition_key: Option<&str>, process_definition_name: Option<&str>, case_instance_id: Option<&str>, case_execution_id: Option<&str>, case_definition_id: Option<&str>, case_definition_key: Option<&str>, case_definition_name: Option<&str>, activity_instance_id_in: Option<&str>, task_name: Option<&str>, task_name_like: Option<&str>, task_description: Option<&str>, task_description_like: Option<&str>, task_definition_key: Option<&str>, task_definition_key_in: Option<&str>, task_delete_reason: Option<&str>, task_delete_reason_like: Option<&str>, task_assignee: Option<&str>, task_assignee_like: Option<&str>, task_owner: Option<&str>, task_owner_like: Option<&str>, task_priority: Option<i32>, assigned: Option<bool>, unassigned: Option<bool>, finished: Option<bool>, unfinished: Option<bool>, process_finished: Option<bool>, process_unfinished: Option<bool>, task_due_date: Option<chrono::DateTime<chrono::FixedOffset>>, task_due_date_before: Option<chrono::DateTime<chrono::FixedOffset>>, task_due_date_after: Option<chrono::DateTime<chrono::FixedOffset>>, without_task_due_date: Option<bool>, task_follow_up_date: Option<chrono::DateTime<chrono::FixedOffset>>, task_follow_up_date_before: Option<chrono::DateTime<chrono::FixedOffset>>, task_follow_up_date_after: Option<chrono::DateTime<chrono::FixedOffset>>, started_before: Option<chrono::DateTime<chrono::FixedOffset>>, started_after: Option<chrono::DateTime<chrono::FixedOffset>>, finished_before: Option<chrono::DateTime<chrono::FixedOffset>>, finished_after: Option<chrono::DateTime<chrono::FixedOffset>>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, task_variables: Option<&str>, process_variables: Option<&str>, variable_names_ignore_case: Option<bool>, variable_values_ignore_case: Option<bool>, task_involved_user: Option<&str>, task_involved_group: Option<&str>, task_had_candidate_user: Option<&str>, task_had_candidate_group: Option<&str>, with_candidate_groups: Option<bool>, without_candidate_groups: Option<bool>) -> Result<models::CountResultDto, Error<GetHistoricTaskInstancesCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_task_id = task_id;
    let p_query_task_parent_task_id = task_parent_task_id;
    let p_query_process_instance_id = process_instance_id;
    let p_query_root_process_instance_id = root_process_instance_id;
    let p_query_process_instance_business_key = process_instance_business_key;
    let p_query_process_instance_business_key_in = process_instance_business_key_in;
    let p_query_process_instance_business_key_like = process_instance_business_key_like;
    let p_query_execution_id = execution_id;
    let p_query_process_definition_id = process_definition_id;
    let p_query_process_definition_key = process_definition_key;
    let p_query_process_definition_name = process_definition_name;
    let p_query_case_instance_id = case_instance_id;
    let p_query_case_execution_id = case_execution_id;
    let p_query_case_definition_id = case_definition_id;
    let p_query_case_definition_key = case_definition_key;
    let p_query_case_definition_name = case_definition_name;
    let p_query_activity_instance_id_in = activity_instance_id_in;
    let p_query_task_name = task_name;
    let p_query_task_name_like = task_name_like;
    let p_query_task_description = task_description;
    let p_query_task_description_like = task_description_like;
    let p_query_task_definition_key = task_definition_key;
    let p_query_task_definition_key_in = task_definition_key_in;
    let p_query_task_delete_reason = task_delete_reason;
    let p_query_task_delete_reason_like = task_delete_reason_like;
    let p_query_task_assignee = task_assignee;
    let p_query_task_assignee_like = task_assignee_like;
    let p_query_task_owner = task_owner;
    let p_query_task_owner_like = task_owner_like;
    let p_query_task_priority = task_priority;
    let p_query_assigned = assigned;
    let p_query_unassigned = unassigned;
    let p_query_finished = finished;
    let p_query_unfinished = unfinished;
    let p_query_process_finished = process_finished;
    let p_query_process_unfinished = process_unfinished;
    let p_query_task_due_date = task_due_date;
    let p_query_task_due_date_before = task_due_date_before;
    let p_query_task_due_date_after = task_due_date_after;
    let p_query_without_task_due_date = without_task_due_date;
    let p_query_task_follow_up_date = task_follow_up_date;
    let p_query_task_follow_up_date_before = task_follow_up_date_before;
    let p_query_task_follow_up_date_after = task_follow_up_date_after;
    let p_query_started_before = started_before;
    let p_query_started_after = started_after;
    let p_query_finished_before = finished_before;
    let p_query_finished_after = finished_after;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_task_variables = task_variables;
    let p_query_process_variables = process_variables;
    let p_query_variable_names_ignore_case = variable_names_ignore_case;
    let p_query_variable_values_ignore_case = variable_values_ignore_case;
    let p_query_task_involved_user = task_involved_user;
    let p_query_task_involved_group = task_involved_group;
    let p_query_task_had_candidate_user = task_had_candidate_user;
    let p_query_task_had_candidate_group = task_had_candidate_group;
    let p_query_with_candidate_groups = with_candidate_groups;
    let p_query_without_candidate_groups = without_candidate_groups;

    let uri_str = format!("{}/history/task/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_task_id {
        req_builder = req_builder.query(&[("taskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_parent_task_id {
        req_builder = req_builder.query(&[("taskParentTaskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_root_process_instance_id {
        req_builder = req_builder.query(&[("rootProcessInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_business_key {
        req_builder = req_builder.query(&[("processInstanceBusinessKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_business_key_in {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_business_key_like {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_name {
        req_builder = req_builder.query(&[("processDefinitionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_execution_id {
        req_builder = req_builder.query(&[("caseExecutionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_definition_id {
        req_builder = req_builder.query(&[("caseDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_definition_key {
        req_builder = req_builder.query(&[("caseDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_definition_name {
        req_builder = req_builder.query(&[("caseDefinitionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_activity_instance_id_in {
        req_builder = req_builder.query(&[("activityInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_name {
        req_builder = req_builder.query(&[("taskName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_name_like {
        req_builder = req_builder.query(&[("taskNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_description {
        req_builder = req_builder.query(&[("taskDescription", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_description_like {
        req_builder = req_builder.query(&[("taskDescriptionLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_definition_key {
        req_builder = req_builder.query(&[("taskDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_definition_key_in {
        req_builder = req_builder.query(&[("taskDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_delete_reason {
        req_builder = req_builder.query(&[("taskDeleteReason", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_delete_reason_like {
        req_builder = req_builder.query(&[("taskDeleteReasonLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_assignee {
        req_builder = req_builder.query(&[("taskAssignee", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_assignee_like {
        req_builder = req_builder.query(&[("taskAssigneeLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_owner {
        req_builder = req_builder.query(&[("taskOwner", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_owner_like {
        req_builder = req_builder.query(&[("taskOwnerLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_priority {
        req_builder = req_builder.query(&[("taskPriority", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_assigned {
        req_builder = req_builder.query(&[("assigned", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_unassigned {
        req_builder = req_builder.query(&[("unassigned", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_finished {
        req_builder = req_builder.query(&[("finished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_unfinished {
        req_builder = req_builder.query(&[("unfinished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_finished {
        req_builder = req_builder.query(&[("processFinished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_unfinished {
        req_builder = req_builder.query(&[("processUnfinished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_due_date {
        req_builder = req_builder.query(&[("taskDueDate", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_task_due_date_before {
        req_builder = req_builder.query(&[("taskDueDateBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_task_due_date_after {
        req_builder = req_builder.query(&[("taskDueDateAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_without_task_due_date {
        req_builder = req_builder.query(&[("withoutTaskDueDate", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_follow_up_date {
        req_builder = req_builder.query(&[("taskFollowUpDate", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_task_follow_up_date_before {
        req_builder = req_builder.query(&[("taskFollowUpDateBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_task_follow_up_date_after {
        req_builder = req_builder.query(&[("taskFollowUpDateAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_started_before {
        req_builder = req_builder.query(&[("startedBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_started_after {
        req_builder = req_builder.query(&[("startedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_finished_before {
        req_builder = req_builder.query(&[("finishedBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_finished_after {
        req_builder = req_builder.query(&[("finishedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_variables {
        req_builder = req_builder.query(&[("taskVariables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_variables {
        req_builder = req_builder.query(&[("processVariables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_names_ignore_case {
        req_builder = req_builder.query(&[("variableNamesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_values_ignore_case {
        req_builder = req_builder.query(&[("variableValuesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_involved_user {
        req_builder = req_builder.query(&[("taskInvolvedUser", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_involved_group {
        req_builder = req_builder.query(&[("taskInvolvedGroup", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_had_candidate_user {
        req_builder = req_builder.query(&[("taskHadCandidateUser", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_had_candidate_group {
        req_builder = req_builder.query(&[("taskHadCandidateGroup", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_candidate_groups {
        req_builder = req_builder.query(&[("withCandidateGroups", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_candidate_groups {
        req_builder = req_builder.query(&[("withoutCandidateGroups", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => serde_json::from_str(&content).map_err(|e| Error::unreadable(status, &url, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::CountResultDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::CountResultDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetHistoricTaskInstancesCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for historic tasks that fulfill the given parameters. This method is slightly more powerful than the [Get Tasks (Historic)](#tag/Historic-Task-Instance/operation/getHistoricTaskInstances) method because it allows filtering by multiple process or task variables of types `String`, `Number` or `Boolean`. The size of the result set can be retrieved by using the [Get Task Count (POST)](#tag/Historic-Task-Instance/operation/queryHistoricTaskInstancesCount) method.
pub async fn query_historic_task_instances(configuration: &configuration::Configuration, first_result: Option<i32>, max_results: Option<i32>, historic_task_instance_query_dto: Option<models::HistoricTaskInstanceQueryDto>) -> Result<Vec<models::HistoricTaskInstanceDto>, Error<QueryHistoricTaskInstancesError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;
    let p_body_historic_task_instance_query_dto = historic_task_instance_query_dto;

    let uri_str = format!("{}/history/task", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref param_value) = p_query_first_result {
        req_builder = req_builder.query(&[("firstResult", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_max_results {
        req_builder = req_builder.query(&[("maxResults", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_historic_task_instance_query_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => serde_json::from_str(&content).map_err(|e| Error::unreadable(status, &url, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricTaskInstanceDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricTaskInstanceDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<QueryHistoricTaskInstancesError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for the number of historic tasks that fulfill the given parameters. Takes the same parameters as the [Get Tasks (Historic)](#tag/Historic-Task-Instance/operation/getHistoricTaskInstances) method. Corresponds to the size of the result set of the [Get Tasks (Historic) (POST)](#tag/Historic-Task-Instance/operation/queryHistoricTaskInstances) method and takes the same parameters.
pub async fn query_historic_task_instances_count(configuration: &configuration::Configuration, historic_task_instance_query_dto: Option<models::HistoricTaskInstanceQueryDto>) -> Result<models::CountResultDto, Error<QueryHistoricTaskInstancesCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_body_historic_task_instance_query_dto = historic_task_instance_query_dto;

    let uri_str = format!("{}/history/task/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_historic_task_instance_query_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => serde_json::from_str(&content).map_err(|e| Error::unreadable(status, &url, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::CountResultDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::CountResultDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<QueryHistoricTaskInstancesCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

