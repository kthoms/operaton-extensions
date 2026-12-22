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


/// struct for typed errors of method [`delete_historic_process_instance`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteHistoricProcessInstanceError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`delete_historic_process_instances_async`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteHistoricProcessInstancesAsyncError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`delete_historic_variable_instances_of_historic_process_instance`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteHistoricVariableInstancesOfHistoricProcessInstanceError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_process_instance`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricProcessInstanceError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_process_instance_duration_report`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricProcessInstanceDurationReportError {
    Status400(models::ExceptionDto),
    Status403(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_process_instances`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricProcessInstancesError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_process_instances_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricProcessInstancesCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_historic_process_instances`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryHistoricProcessInstancesError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_historic_process_instances_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryHistoricProcessInstancesCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`set_removal_time_async`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SetRemovalTimeAsyncError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Deletes a process instance from the history by id.
pub async fn delete_historic_process_instance(configuration: &configuration::Configuration, id: &str, fail_if_not_exists: Option<bool>) -> Result<(), Error<DeleteHistoricProcessInstanceError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_query_fail_if_not_exists = fail_if_not_exists;

    let uri_str = format!("{}/history/process-instance/{id}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::DELETE, &uri_str);

    if let Some(ref param_value) = p_query_fail_if_not_exists {
        req_builder = req_builder.query(&[("failIfNotExists", &param_value.to_string())]);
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

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<DeleteHistoricProcessInstanceError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Delete multiple historic process instances asynchronously (batch). At least `historicProcessInstanceIds` or `historicProcessInstanceQuery` has to be provided. If both are provided then all instances matching query criterion and instances from the list will be deleted.
pub async fn delete_historic_process_instances_async(configuration: &configuration::Configuration, delete_historic_process_instances_dto: Option<models::DeleteHistoricProcessInstancesDto>) -> Result<models::BatchDto, Error<DeleteHistoricProcessInstancesAsyncError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_body_delete_historic_process_instances_dto = delete_historic_process_instances_dto;

    let uri_str = format!("{}/history/process-instance/delete", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_delete_historic_process_instances_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::BatchDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::BatchDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<DeleteHistoricProcessInstancesAsyncError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Deletes all variables of a process instance from the history by id.
pub async fn delete_historic_variable_instances_of_historic_process_instance(configuration: &configuration::Configuration, id: &str) -> Result<(), Error<DeleteHistoricVariableInstancesOfHistoricProcessInstanceError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/history/process-instance/{id}/variable-instances", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::DELETE, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<DeleteHistoricVariableInstancesOfHistoricProcessInstanceError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves a historic process instance by id, according to the `HistoricProcessInstance` interface in the engine.
pub async fn get_historic_process_instance(configuration: &configuration::Configuration, id: &str) -> Result<models::HistoricProcessInstanceDto, Error<GetHistoricProcessInstanceError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/history/process-instance/{id}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::HistoricProcessInstanceDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::HistoricProcessInstanceDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetHistoricProcessInstanceError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves a report about the duration of completed process instances, grouped by a period. These reports include the maximum, minimum and average duration of all completed process instances which were started in a given period.  **Note:** This only includes historic data.
pub async fn get_historic_process_instance_duration_report(configuration: &configuration::Configuration, report_type: &str, period_unit: &str, process_definition_id_in: Option<&str>, process_definition_key_in: Option<&str>, started_before: Option<chrono::DateTime<chrono::FixedOffset>>, started_after: Option<chrono::DateTime<chrono::FixedOffset>>) -> Result<Vec<models::DurationReportResultDto>, Error<GetHistoricProcessInstanceDurationReportError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_report_type = report_type;
    let p_query_period_unit = period_unit;
    let p_query_process_definition_id_in = process_definition_id_in;
    let p_query_process_definition_key_in = process_definition_key_in;
    let p_query_started_before = started_before;
    let p_query_started_after = started_after;

    let uri_str = format!("{}/history/process-instance/report", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    req_builder = req_builder.query(&[("reportType", &p_query_report_type.to_string())]);
    req_builder = req_builder.query(&[("periodUnit", &p_query_period_unit.to_string())]);
    if let Some(ref param_value) = p_query_process_definition_id_in {
        req_builder = req_builder.query(&[("processDefinitionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key_in {
        req_builder = req_builder.query(&[("processDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_started_before {
        req_builder = req_builder.query(&[("startedBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_started_after {
        req_builder = req_builder.query(&[("startedAfter", &crate::dates::format_date(param_value)?)]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::DurationReportResultDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::DurationReportResultDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetHistoricProcessInstanceDurationReportError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for historic process instances that fulfill the given parameters. The size of the result set can be retrieved by using the [Get Process Instance Count](#tag/Historic-Process-Instance/operation/getHistoricProcessInstancesCount) method.
pub async fn get_historic_process_instances(configuration: &configuration::Configuration, sort_by: Option<&str>, sort_order: Option<&str>, first_result: Option<i32>, max_results: Option<i32>, process_instance_id: Option<&str>, process_instance_ids: Option<&str>, process_instance_id_not_in: Option<&str>, process_definition_id: Option<&str>, process_definition_key: Option<&str>, process_definition_key_in: Option<&str>, process_definition_name: Option<&str>, process_definition_name_like: Option<&str>, process_definition_key_not_in: Option<&str>, process_instance_business_key: Option<&str>, process_instance_business_key_in: Option<&str>, process_instance_business_key_like: Option<&str>, root_process_instances: Option<bool>, root_process_instance_id: Option<&str>, finished: Option<bool>, unfinished: Option<bool>, with_jobs_retrying: Option<bool>, with_incidents: Option<bool>, with_root_incidents: Option<bool>, incident_id_in: Option<&str>, incident_type: Option<&str>, incident_status: Option<&str>, incident_message: Option<&str>, incident_message_like: Option<&str>, started_before: Option<chrono::DateTime<chrono::FixedOffset>>, started_after: Option<chrono::DateTime<chrono::FixedOffset>>, finished_before: Option<chrono::DateTime<chrono::FixedOffset>>, finished_after: Option<chrono::DateTime<chrono::FixedOffset>>, executed_activity_after: Option<chrono::DateTime<chrono::FixedOffset>>, executed_activity_before: Option<chrono::DateTime<chrono::FixedOffset>>, executed_job_after: Option<chrono::DateTime<chrono::FixedOffset>>, executed_job_before: Option<chrono::DateTime<chrono::FixedOffset>>, started_by: Option<&str>, super_process_instance_id: Option<&str>, sub_process_instance_id: Option<&str>, super_case_instance_id: Option<&str>, sub_case_instance_id: Option<&str>, case_instance_id: Option<&str>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, activity_id_in: Option<&str>, executed_activity_id_in: Option<&str>, active_activity_id_in: Option<&str>, active: Option<bool>, suspended: Option<bool>, completed: Option<bool>, externally_terminated: Option<bool>, internally_terminated: Option<bool>, variables: Option<&str>, variable_names_ignore_case: Option<bool>, variable_values_ignore_case: Option<bool>) -> Result<Vec<models::HistoricProcessInstanceDto>, Error<GetHistoricProcessInstancesError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_sort_by = sort_by;
    let p_query_sort_order = sort_order;
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;
    let p_query_process_instance_id = process_instance_id;
    let p_query_process_instance_ids = process_instance_ids;
    let p_query_process_instance_id_not_in = process_instance_id_not_in;
    let p_query_process_definition_id = process_definition_id;
    let p_query_process_definition_key = process_definition_key;
    let p_query_process_definition_key_in = process_definition_key_in;
    let p_query_process_definition_name = process_definition_name;
    let p_query_process_definition_name_like = process_definition_name_like;
    let p_query_process_definition_key_not_in = process_definition_key_not_in;
    let p_query_process_instance_business_key = process_instance_business_key;
    let p_query_process_instance_business_key_in = process_instance_business_key_in;
    let p_query_process_instance_business_key_like = process_instance_business_key_like;
    let p_query_root_process_instances = root_process_instances;
    let p_query_root_process_instance_id = root_process_instance_id;
    let p_query_finished = finished;
    let p_query_unfinished = unfinished;
    let p_query_with_jobs_retrying = with_jobs_retrying;
    let p_query_with_incidents = with_incidents;
    let p_query_with_root_incidents = with_root_incidents;
    let p_query_incident_id_in = incident_id_in;
    let p_query_incident_type = incident_type;
    let p_query_incident_status = incident_status;
    let p_query_incident_message = incident_message;
    let p_query_incident_message_like = incident_message_like;
    let p_query_started_before = started_before;
    let p_query_started_after = started_after;
    let p_query_finished_before = finished_before;
    let p_query_finished_after = finished_after;
    let p_query_executed_activity_after = executed_activity_after;
    let p_query_executed_activity_before = executed_activity_before;
    let p_query_executed_job_after = executed_job_after;
    let p_query_executed_job_before = executed_job_before;
    let p_query_started_by = started_by;
    let p_query_super_process_instance_id = super_process_instance_id;
    let p_query_sub_process_instance_id = sub_process_instance_id;
    let p_query_super_case_instance_id = super_case_instance_id;
    let p_query_sub_case_instance_id = sub_case_instance_id;
    let p_query_case_instance_id = case_instance_id;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_activity_id_in = activity_id_in;
    let p_query_executed_activity_id_in = executed_activity_id_in;
    let p_query_active_activity_id_in = active_activity_id_in;
    let p_query_active = active;
    let p_query_suspended = suspended;
    let p_query_completed = completed;
    let p_query_externally_terminated = externally_terminated;
    let p_query_internally_terminated = internally_terminated;
    let p_query_variables = variables;
    let p_query_variable_names_ignore_case = variable_names_ignore_case;
    let p_query_variable_values_ignore_case = variable_values_ignore_case;

    let uri_str = format!("{}/history/process-instance", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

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
    if let Some(ref param_value) = p_query_process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_ids {
        req_builder = req_builder.query(&[("processInstanceIds", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id_not_in {
        req_builder = req_builder.query(&[("processInstanceIdNotIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key_in {
        req_builder = req_builder.query(&[("processDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_name {
        req_builder = req_builder.query(&[("processDefinitionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_name_like {
        req_builder = req_builder.query(&[("processDefinitionNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key_not_in {
        req_builder = req_builder.query(&[("processDefinitionKeyNotIn", &param_value.to_string())]);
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
    if let Some(ref param_value) = p_query_root_process_instances {
        req_builder = req_builder.query(&[("rootProcessInstances", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_root_process_instance_id {
        req_builder = req_builder.query(&[("rootProcessInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_finished {
        req_builder = req_builder.query(&[("finished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_unfinished {
        req_builder = req_builder.query(&[("unfinished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_jobs_retrying {
        req_builder = req_builder.query(&[("withJobsRetrying", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_incidents {
        req_builder = req_builder.query(&[("withIncidents", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_root_incidents {
        req_builder = req_builder.query(&[("withRootIncidents", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incident_id_in {
        req_builder = req_builder.query(&[("incidentIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incident_type {
        req_builder = req_builder.query(&[("incidentType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incident_status {
        req_builder = req_builder.query(&[("incidentStatus", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incident_message {
        req_builder = req_builder.query(&[("incidentMessage", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incident_message_like {
        req_builder = req_builder.query(&[("incidentMessageLike", &param_value.to_string())]);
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
    if let Some(ref param_value) = p_query_executed_activity_after {
        req_builder = req_builder.query(&[("executedActivityAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_executed_activity_before {
        req_builder = req_builder.query(&[("executedActivityBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_executed_job_after {
        req_builder = req_builder.query(&[("executedJobAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_executed_job_before {
        req_builder = req_builder.query(&[("executedJobBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_started_by {
        req_builder = req_builder.query(&[("startedBy", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_super_process_instance_id {
        req_builder = req_builder.query(&[("superProcessInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_sub_process_instance_id {
        req_builder = req_builder.query(&[("subProcessInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_super_case_instance_id {
        req_builder = req_builder.query(&[("superCaseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_sub_case_instance_id {
        req_builder = req_builder.query(&[("subCaseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_activity_id_in {
        req_builder = req_builder.query(&[("activityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_executed_activity_id_in {
        req_builder = req_builder.query(&[("executedActivityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_active_activity_id_in {
        req_builder = req_builder.query(&[("activeActivityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_active {
        req_builder = req_builder.query(&[("active", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_suspended {
        req_builder = req_builder.query(&[("suspended", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_completed {
        req_builder = req_builder.query(&[("completed", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_externally_terminated {
        req_builder = req_builder.query(&[("externallyTerminated", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_internally_terminated {
        req_builder = req_builder.query(&[("internallyTerminated", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variables {
        req_builder = req_builder.query(&[("variables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_names_ignore_case {
        req_builder = req_builder.query(&[("variableNamesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_values_ignore_case {
        req_builder = req_builder.query(&[("variableValuesIgnoreCase", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricProcessInstanceDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricProcessInstanceDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetHistoricProcessInstancesError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for the number of historic process instances that fulfill the given parameters. Takes the same parameters as the [Get Process Instances](#tag/Historic-Process-Instance/operation/getHistoricProcessInstances) method.
pub async fn get_historic_process_instances_count(configuration: &configuration::Configuration, process_instance_id: Option<&str>, process_instance_ids: Option<&str>, process_instance_id_not_in: Option<&str>, process_definition_id: Option<&str>, process_definition_key: Option<&str>, process_definition_key_in: Option<&str>, process_definition_name: Option<&str>, process_definition_name_like: Option<&str>, process_definition_key_not_in: Option<&str>, process_instance_business_key: Option<&str>, process_instance_business_key_in: Option<&str>, process_instance_business_key_like: Option<&str>, root_process_instances: Option<bool>, root_process_instance_id: Option<&str>, finished: Option<bool>, unfinished: Option<bool>, with_jobs_retrying: Option<bool>, with_incidents: Option<bool>, with_root_incidents: Option<bool>, incident_id_in: Option<&str>, incident_type: Option<&str>, incident_status: Option<&str>, incident_message: Option<&str>, incident_message_like: Option<&str>, started_before: Option<chrono::DateTime<chrono::FixedOffset>>, started_after: Option<chrono::DateTime<chrono::FixedOffset>>, finished_before: Option<chrono::DateTime<chrono::FixedOffset>>, finished_after: Option<chrono::DateTime<chrono::FixedOffset>>, executed_activity_after: Option<chrono::DateTime<chrono::FixedOffset>>, executed_activity_before: Option<chrono::DateTime<chrono::FixedOffset>>, executed_job_after: Option<chrono::DateTime<chrono::FixedOffset>>, executed_job_before: Option<chrono::DateTime<chrono::FixedOffset>>, started_by: Option<&str>, super_process_instance_id: Option<&str>, sub_process_instance_id: Option<&str>, super_case_instance_id: Option<&str>, sub_case_instance_id: Option<&str>, case_instance_id: Option<&str>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, activity_id_in: Option<&str>, executed_activity_id_in: Option<&str>, active_activity_id_in: Option<&str>, active: Option<bool>, suspended: Option<bool>, completed: Option<bool>, externally_terminated: Option<bool>, internally_terminated: Option<bool>, variables: Option<&str>, variable_names_ignore_case: Option<bool>, variable_values_ignore_case: Option<bool>) -> Result<models::CountResultDto, Error<GetHistoricProcessInstancesCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_process_instance_id = process_instance_id;
    let p_query_process_instance_ids = process_instance_ids;
    let p_query_process_instance_id_not_in = process_instance_id_not_in;
    let p_query_process_definition_id = process_definition_id;
    let p_query_process_definition_key = process_definition_key;
    let p_query_process_definition_key_in = process_definition_key_in;
    let p_query_process_definition_name = process_definition_name;
    let p_query_process_definition_name_like = process_definition_name_like;
    let p_query_process_definition_key_not_in = process_definition_key_not_in;
    let p_query_process_instance_business_key = process_instance_business_key;
    let p_query_process_instance_business_key_in = process_instance_business_key_in;
    let p_query_process_instance_business_key_like = process_instance_business_key_like;
    let p_query_root_process_instances = root_process_instances;
    let p_query_root_process_instance_id = root_process_instance_id;
    let p_query_finished = finished;
    let p_query_unfinished = unfinished;
    let p_query_with_jobs_retrying = with_jobs_retrying;
    let p_query_with_incidents = with_incidents;
    let p_query_with_root_incidents = with_root_incidents;
    let p_query_incident_id_in = incident_id_in;
    let p_query_incident_type = incident_type;
    let p_query_incident_status = incident_status;
    let p_query_incident_message = incident_message;
    let p_query_incident_message_like = incident_message_like;
    let p_query_started_before = started_before;
    let p_query_started_after = started_after;
    let p_query_finished_before = finished_before;
    let p_query_finished_after = finished_after;
    let p_query_executed_activity_after = executed_activity_after;
    let p_query_executed_activity_before = executed_activity_before;
    let p_query_executed_job_after = executed_job_after;
    let p_query_executed_job_before = executed_job_before;
    let p_query_started_by = started_by;
    let p_query_super_process_instance_id = super_process_instance_id;
    let p_query_sub_process_instance_id = sub_process_instance_id;
    let p_query_super_case_instance_id = super_case_instance_id;
    let p_query_sub_case_instance_id = sub_case_instance_id;
    let p_query_case_instance_id = case_instance_id;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_activity_id_in = activity_id_in;
    let p_query_executed_activity_id_in = executed_activity_id_in;
    let p_query_active_activity_id_in = active_activity_id_in;
    let p_query_active = active;
    let p_query_suspended = suspended;
    let p_query_completed = completed;
    let p_query_externally_terminated = externally_terminated;
    let p_query_internally_terminated = internally_terminated;
    let p_query_variables = variables;
    let p_query_variable_names_ignore_case = variable_names_ignore_case;
    let p_query_variable_values_ignore_case = variable_values_ignore_case;

    let uri_str = format!("{}/history/process-instance/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_ids {
        req_builder = req_builder.query(&[("processInstanceIds", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id_not_in {
        req_builder = req_builder.query(&[("processInstanceIdNotIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key_in {
        req_builder = req_builder.query(&[("processDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_name {
        req_builder = req_builder.query(&[("processDefinitionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_name_like {
        req_builder = req_builder.query(&[("processDefinitionNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key_not_in {
        req_builder = req_builder.query(&[("processDefinitionKeyNotIn", &param_value.to_string())]);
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
    if let Some(ref param_value) = p_query_root_process_instances {
        req_builder = req_builder.query(&[("rootProcessInstances", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_root_process_instance_id {
        req_builder = req_builder.query(&[("rootProcessInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_finished {
        req_builder = req_builder.query(&[("finished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_unfinished {
        req_builder = req_builder.query(&[("unfinished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_jobs_retrying {
        req_builder = req_builder.query(&[("withJobsRetrying", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_incidents {
        req_builder = req_builder.query(&[("withIncidents", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_root_incidents {
        req_builder = req_builder.query(&[("withRootIncidents", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incident_id_in {
        req_builder = req_builder.query(&[("incidentIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incident_type {
        req_builder = req_builder.query(&[("incidentType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incident_status {
        req_builder = req_builder.query(&[("incidentStatus", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incident_message {
        req_builder = req_builder.query(&[("incidentMessage", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incident_message_like {
        req_builder = req_builder.query(&[("incidentMessageLike", &param_value.to_string())]);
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
    if let Some(ref param_value) = p_query_executed_activity_after {
        req_builder = req_builder.query(&[("executedActivityAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_executed_activity_before {
        req_builder = req_builder.query(&[("executedActivityBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_executed_job_after {
        req_builder = req_builder.query(&[("executedJobAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_executed_job_before {
        req_builder = req_builder.query(&[("executedJobBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_started_by {
        req_builder = req_builder.query(&[("startedBy", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_super_process_instance_id {
        req_builder = req_builder.query(&[("superProcessInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_sub_process_instance_id {
        req_builder = req_builder.query(&[("subProcessInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_super_case_instance_id {
        req_builder = req_builder.query(&[("superCaseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_sub_case_instance_id {
        req_builder = req_builder.query(&[("subCaseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_activity_id_in {
        req_builder = req_builder.query(&[("activityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_executed_activity_id_in {
        req_builder = req_builder.query(&[("executedActivityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_active_activity_id_in {
        req_builder = req_builder.query(&[("activeActivityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_active {
        req_builder = req_builder.query(&[("active", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_suspended {
        req_builder = req_builder.query(&[("suspended", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_completed {
        req_builder = req_builder.query(&[("completed", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_externally_terminated {
        req_builder = req_builder.query(&[("externallyTerminated", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_internally_terminated {
        req_builder = req_builder.query(&[("internallyTerminated", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variables {
        req_builder = req_builder.query(&[("variables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_names_ignore_case {
        req_builder = req_builder.query(&[("variableNamesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_values_ignore_case {
        req_builder = req_builder.query(&[("variableValuesIgnoreCase", &param_value.to_string())]);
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
        let entity: Option<GetHistoricProcessInstancesCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for historic process instances that fulfill the given parameters. This method is slightly more powerful than the [Get Process Instance](#tag/Historic-Process-Instance/operation/getHistoricProcessInstances) because it allows filtering by multiple process variables of types `String`, `Number` or `Boolean`.
pub async fn query_historic_process_instances(configuration: &configuration::Configuration, first_result: Option<i32>, max_results: Option<i32>, historic_process_instance_query_dto: Option<models::HistoricProcessInstanceQueryDto>) -> Result<Vec<models::HistoricProcessInstanceDto>, Error<QueryHistoricProcessInstancesError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;
    let p_body_historic_process_instance_query_dto = historic_process_instance_query_dto;

    let uri_str = format!("{}/history/process-instance", configuration.base_path.trim_end_matches('/'));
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
    req_builder = req_builder.json(&p_body_historic_process_instance_query_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricProcessInstanceDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricProcessInstanceDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<QueryHistoricProcessInstancesError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for the number of historic process instances that fulfill the given parameters. This method takes the same message body as the [Get Process Instances (POST)](#tag/Historic-Process-Instance/operation/queryHistoricProcessInstances) method and therefore it is slightly more powerful than the [Get Process Instance Count](#tag/Historic-Process-Instance/operation/getHistoricProcessInstancesCount) method.
pub async fn query_historic_process_instances_count(configuration: &configuration::Configuration, historic_process_instance_query_dto: Option<models::HistoricProcessInstanceQueryDto>) -> Result<models::CountResultDto, Error<QueryHistoricProcessInstancesCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_body_historic_process_instance_query_dto = historic_process_instance_query_dto;

    let uri_str = format!("{}/history/process-instance/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_historic_process_instance_query_dto);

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
        let entity: Option<QueryHistoricProcessInstancesCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Sets the removal time to multiple historic process instances asynchronously (batch).  At least `historicProcessInstanceIds` or `historicProcessInstanceQuery` has to be provided. If both are provided, all instances matching query criterion and instances from the list will be updated with a removal time.
pub async fn set_removal_time_async(configuration: &configuration::Configuration, set_removal_time_to_historic_process_instances_dto: Option<models::SetRemovalTimeToHistoricProcessInstancesDto>) -> Result<models::BatchDto, Error<SetRemovalTimeAsyncError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_body_set_removal_time_to_historic_process_instances_dto = set_removal_time_to_historic_process_instances_dto;

    let uri_str = format!("{}/history/process-instance/set-removal-time", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_set_removal_time_to_historic_process_instances_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::BatchDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::BatchDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<SetRemovalTimeAsyncError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

