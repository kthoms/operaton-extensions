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


/// struct for typed errors of method [`get_historic_job_log`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricJobLogError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_job_logs`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricJobLogsError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_job_logs_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricJobLogsCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_stacktrace_historic_job_log`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetStacktraceHistoricJobLogError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_historic_job_logs`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryHistoricJobLogsError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_historic_job_logs_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryHistoricJobLogsCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Retrieves a historic job log by id.
pub async fn get_historic_job_log(configuration: &configuration::Configuration, id: &str) -> Result<models::HistoricJobLogDto, Error<GetHistoricJobLogError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/history/job-log/{id}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::HistoricJobLogDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::HistoricJobLogDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetHistoricJobLogError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for historic job logs that fulfill the given parameters. The size of the result set can be retrieved by using the [Get Job Log Count](#tag/Historic-Job-Log/operation/getHistoricJobLogsCount) method.
pub async fn get_historic_job_logs(configuration: &configuration::Configuration, log_id: Option<&str>, job_id: Option<&str>, job_exception_message: Option<&str>, job_definition_id: Option<&str>, job_definition_type: Option<&str>, job_definition_configuration: Option<&str>, activity_id_in: Option<&str>, failed_activity_id_in: Option<&str>, execution_id_in: Option<&str>, process_instance_id: Option<&str>, process_definition_id: Option<&str>, process_definition_key: Option<&str>, deployment_id: Option<&str>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, hostname: Option<&str>, job_priority_lower_than_or_equals: Option<i64>, job_priority_higher_than_or_equals: Option<i64>, creation_log: Option<bool>, failure_log: Option<bool>, success_log: Option<bool>, deletion_log: Option<bool>, sort_by: Option<&str>, sort_order: Option<&str>, first_result: Option<i32>, max_results: Option<i32>) -> Result<Vec<models::HistoricJobLogDto>, Error<GetHistoricJobLogsError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_log_id = log_id;
    let p_query_job_id = job_id;
    let p_query_job_exception_message = job_exception_message;
    let p_query_job_definition_id = job_definition_id;
    let p_query_job_definition_type = job_definition_type;
    let p_query_job_definition_configuration = job_definition_configuration;
    let p_query_activity_id_in = activity_id_in;
    let p_query_failed_activity_id_in = failed_activity_id_in;
    let p_query_execution_id_in = execution_id_in;
    let p_query_process_instance_id = process_instance_id;
    let p_query_process_definition_id = process_definition_id;
    let p_query_process_definition_key = process_definition_key;
    let p_query_deployment_id = deployment_id;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_hostname = hostname;
    let p_query_job_priority_lower_than_or_equals = job_priority_lower_than_or_equals;
    let p_query_job_priority_higher_than_or_equals = job_priority_higher_than_or_equals;
    let p_query_creation_log = creation_log;
    let p_query_failure_log = failure_log;
    let p_query_success_log = success_log;
    let p_query_deletion_log = deletion_log;
    let p_query_sort_by = sort_by;
    let p_query_sort_order = sort_order;
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;

    let uri_str = format!("{}/history/job-log", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_log_id {
        req_builder = req_builder.query(&[("logId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_job_id {
        req_builder = req_builder.query(&[("jobId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_job_exception_message {
        req_builder = req_builder.query(&[("jobExceptionMessage", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_job_definition_id {
        req_builder = req_builder.query(&[("jobDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_job_definition_type {
        req_builder = req_builder.query(&[("jobDefinitionType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_job_definition_configuration {
        req_builder = req_builder.query(&[("jobDefinitionConfiguration", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_activity_id_in {
        req_builder = req_builder.query(&[("activityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_failed_activity_id_in {
        req_builder = req_builder.query(&[("failedActivityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_execution_id_in {
        req_builder = req_builder.query(&[("executionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_deployment_id {
        req_builder = req_builder.query(&[("deploymentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_hostname {
        req_builder = req_builder.query(&[("hostname", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_job_priority_lower_than_or_equals {
        req_builder = req_builder.query(&[("jobPriorityLowerThanOrEquals", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_job_priority_higher_than_or_equals {
        req_builder = req_builder.query(&[("jobPriorityHigherThanOrEquals", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_creation_log {
        req_builder = req_builder.query(&[("creationLog", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_failure_log {
        req_builder = req_builder.query(&[("failureLog", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_success_log {
        req_builder = req_builder.query(&[("successLog", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_deletion_log {
        req_builder = req_builder.query(&[("deletionLog", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricJobLogDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricJobLogDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetHistoricJobLogsError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for the number of historic job logs that fulfill the given parameters. Takes the same parameters as the [Get Job Logs](#tag/Historic-Job-Log/operation/getHistoricJobLogs) method.
pub async fn get_historic_job_logs_count(configuration: &configuration::Configuration, log_id: Option<&str>, job_id: Option<&str>, job_exception_message: Option<&str>, job_definition_id: Option<&str>, job_definition_type: Option<&str>, job_definition_configuration: Option<&str>, activity_id_in: Option<&str>, failed_activity_id_in: Option<&str>, execution_id_in: Option<&str>, process_instance_id: Option<&str>, process_definition_id: Option<&str>, process_definition_key: Option<&str>, deployment_id: Option<&str>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, hostname: Option<&str>, job_priority_lower_than_or_equals: Option<i64>, job_priority_higher_than_or_equals: Option<i64>, creation_log: Option<bool>, failure_log: Option<bool>, success_log: Option<bool>, deletion_log: Option<bool>) -> Result<models::CountResultDto, Error<GetHistoricJobLogsCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_log_id = log_id;
    let p_query_job_id = job_id;
    let p_query_job_exception_message = job_exception_message;
    let p_query_job_definition_id = job_definition_id;
    let p_query_job_definition_type = job_definition_type;
    let p_query_job_definition_configuration = job_definition_configuration;
    let p_query_activity_id_in = activity_id_in;
    let p_query_failed_activity_id_in = failed_activity_id_in;
    let p_query_execution_id_in = execution_id_in;
    let p_query_process_instance_id = process_instance_id;
    let p_query_process_definition_id = process_definition_id;
    let p_query_process_definition_key = process_definition_key;
    let p_query_deployment_id = deployment_id;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_hostname = hostname;
    let p_query_job_priority_lower_than_or_equals = job_priority_lower_than_or_equals;
    let p_query_job_priority_higher_than_or_equals = job_priority_higher_than_or_equals;
    let p_query_creation_log = creation_log;
    let p_query_failure_log = failure_log;
    let p_query_success_log = success_log;
    let p_query_deletion_log = deletion_log;

    let uri_str = format!("{}/history/job-log/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_log_id {
        req_builder = req_builder.query(&[("logId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_job_id {
        req_builder = req_builder.query(&[("jobId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_job_exception_message {
        req_builder = req_builder.query(&[("jobExceptionMessage", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_job_definition_id {
        req_builder = req_builder.query(&[("jobDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_job_definition_type {
        req_builder = req_builder.query(&[("jobDefinitionType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_job_definition_configuration {
        req_builder = req_builder.query(&[("jobDefinitionConfiguration", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_activity_id_in {
        req_builder = req_builder.query(&[("activityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_failed_activity_id_in {
        req_builder = req_builder.query(&[("failedActivityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_execution_id_in {
        req_builder = req_builder.query(&[("executionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_deployment_id {
        req_builder = req_builder.query(&[("deploymentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_hostname {
        req_builder = req_builder.query(&[("hostname", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_job_priority_lower_than_or_equals {
        req_builder = req_builder.query(&[("jobPriorityLowerThanOrEquals", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_job_priority_higher_than_or_equals {
        req_builder = req_builder.query(&[("jobPriorityHigherThanOrEquals", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_creation_log {
        req_builder = req_builder.query(&[("creationLog", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_failure_log {
        req_builder = req_builder.query(&[("failureLog", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_success_log {
        req_builder = req_builder.query(&[("successLog", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_deletion_log {
        req_builder = req_builder.query(&[("deletionLog", &param_value.to_string())]);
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
        let entity: Option<GetHistoricJobLogsCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the corresponding exception stacktrace to the passed historic job log by id.
pub async fn get_stacktrace_historic_job_log(configuration: &configuration::Configuration, id: &str) -> Result<String, Error<GetStacktraceHistoricJobLogError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/history/job-log/{id}/stacktrace", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
            ContentType::Text => return Ok(content),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `String`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetStacktraceHistoricJobLogError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for historic job logs that fulfill the given parameters. This method is slightly more powerful than the [Get Job Logs](#tag/Historic-Job-Log/operation/getHistoricJobLogs) method because it allows filtering by historic job logs values of the different types `String`, `Number` or `Boolean`.
pub async fn query_historic_job_logs(configuration: &configuration::Configuration, first_result: Option<i32>, max_results: Option<i32>, historic_job_log_query_dto: Option<models::HistoricJobLogQueryDto>) -> Result<Vec<models::HistoricJobLogDto>, Error<QueryHistoricJobLogsError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;
    let p_body_historic_job_log_query_dto = historic_job_log_query_dto;

    let uri_str = format!("{}/history/job-log", configuration.base_path.trim_end_matches('/'));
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
    req_builder = req_builder.json(&p_body_historic_job_log_query_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricJobLogDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricJobLogDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<QueryHistoricJobLogsError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for the number of historic job logs that fulfill the given parameters. This method takes the same message body as the [Get Job Logs (POST)](#tag/Historic-Job-Log/operation/queryHistoricJobLogs) method and therefore it is slightly more powerful than the [Get Job Log Count](#tag/Historic-Job-Log/operation/getHistoricJobLogsCount) method.
pub async fn query_historic_job_logs_count(configuration: &configuration::Configuration, historic_job_log_query_dto: Option<models::HistoricJobLogQueryDto>) -> Result<models::CountResultDto, Error<QueryHistoricJobLogsCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_body_historic_job_log_query_dto = historic_job_log_query_dto;

    let uri_str = format!("{}/history/job-log/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_historic_job_log_query_dto);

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
        let entity: Option<QueryHistoricJobLogsCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

