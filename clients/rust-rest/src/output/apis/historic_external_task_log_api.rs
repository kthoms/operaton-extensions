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

/// struct for passing parameters to the method [`get_error_details_historic_external_task_log`]
#[derive(Clone, Debug)]
pub struct GetErrorDetailsHistoricExternalTaskLogParams {
    /// The id of the historic external task log to get the error details for.
    pub id: String
}

impl GetErrorDetailsHistoricExternalTaskLogParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_historic_external_task_log`]
#[derive(Clone, Debug)]
pub struct GetHistoricExternalTaskLogParams {
    /// The id of the log entry.
    pub id: String
}

impl GetHistoricExternalTaskLogParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_historic_external_task_logs`]
#[derive(Clone, Debug, Default)]
pub struct GetHistoricExternalTaskLogsParams {
    /// Filter by historic external task log id.
    pub log_id: Option<String>,
    /// Filter by external task id.
    pub external_task_id: Option<String>,
    /// Filter by an external task topic.
    pub topic_name: Option<String>,
    /// Filter by the id of the worker that the task was most recently locked by.
    pub worker_id: Option<String>,
    /// Filter by external task exception message.
    pub error_message: Option<String>,
    /// Only include historic external task logs which belong to one of the passed activity ids.
    pub activity_id_in: Option<String>,
    /// Only include historic external task logs which belong to one of the passed activity instance ids.
    pub activity_instance_id_in: Option<String>,
    /// Only include historic external task logs which belong to one of the passed execution ids.
    pub execution_id_in: Option<String>,
    /// Filter by process instance id.
    pub process_instance_id: Option<String>,
    /// Filter by process definition id.
    pub process_definition_id: Option<String>,
    /// Filter by process definition key.
    pub process_definition_key: Option<String>,
    /// Only include historic external task log entries which belong to one of the passed and comma-separated tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include historic external task log entries that belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Only include logs for which the associated external task had a priority lower than or equal to the given value. Value must be a valid `long` value.
    pub priority_lower_than_or_equals: Option<i64>,
    /// Only include logs for which the associated external task had a priority higher than or equal to the given value. Value must be a valid `long` value.
    pub priority_higher_than_or_equals: Option<i64>,
    /// Only include creation logs. Value may only be `true`, as `false` is the default behavior.
    pub creation_log: Option<bool>,
    /// Only include failure logs. Value may only be `true`, as `false` is the default behavior.
    pub failure_log: Option<bool>,
    /// Only include success logs. Value may only be `true`, as `false` is the default behavior.
    pub success_log: Option<bool>,
    /// Only include deletion logs. Value may only be `true`, as `false` is the default behavior.
    pub deletion_log: Option<bool>,
    /// Sort the results lexicographically by a given criterion. Must be used in conjunction with the sortOrder parameter.
    pub sort_by: Option<String>,
    /// Sort the results in a given order. Values may be asc for ascending order or desc for descending order. Must be used in conjunction with the sortBy parameter.
    pub sort_order: Option<String>,
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>
}

/// struct for passing parameters to the method [`get_historic_external_task_logs_count`]
#[derive(Clone, Debug, Default)]
pub struct GetHistoricExternalTaskLogsCountParams {
    /// Filter by historic external task log id.
    pub log_id: Option<String>,
    /// Filter by external task id.
    pub external_task_id: Option<String>,
    /// Filter by an external task topic.
    pub topic_name: Option<String>,
    /// Filter by the id of the worker that the task was most recently locked by.
    pub worker_id: Option<String>,
    /// Filter by external task exception message.
    pub error_message: Option<String>,
    /// Only include historic external task logs which belong to one of the passed activity ids.
    pub activity_id_in: Option<String>,
    /// Only include historic external task logs which belong to one of the passed activity instance ids.
    pub activity_instance_id_in: Option<String>,
    /// Only include historic external task logs which belong to one of the passed execution ids.
    pub execution_id_in: Option<String>,
    /// Filter by process instance id.
    pub process_instance_id: Option<String>,
    /// Filter by process definition id.
    pub process_definition_id: Option<String>,
    /// Filter by process definition key.
    pub process_definition_key: Option<String>,
    /// Only include historic external task log entries which belong to one of the passed and comma-separated tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include historic external task log entries that belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Only include logs for which the associated external task had a priority lower than or equal to the given value. Value must be a valid `long` value.
    pub priority_lower_than_or_equals: Option<i64>,
    /// Only include logs for which the associated external task had a priority higher than or equal to the given value. Value must be a valid `long` value.
    pub priority_higher_than_or_equals: Option<i64>,
    /// Only include creation logs. Value may only be `true`, as `false` is the default behavior.
    pub creation_log: Option<bool>,
    /// Only include failure logs. Value may only be `true`, as `false` is the default behavior.
    pub failure_log: Option<bool>,
    /// Only include success logs. Value may only be `true`, as `false` is the default behavior.
    pub success_log: Option<bool>,
    /// Only include deletion logs. Value may only be `true`, as `false` is the default behavior.
    pub deletion_log: Option<bool>
}

/// struct for passing parameters to the method [`query_historic_external_task_logs`]
#[derive(Clone, Debug, Default)]
pub struct QueryHistoricExternalTaskLogsParams {
    pub historic_external_task_log_query_dto: Option<models::HistoricExternalTaskLogQueryDto>
}

/// struct for passing parameters to the method [`query_historic_external_task_logs_count`]
#[derive(Clone, Debug, Default)]
pub struct QueryHistoricExternalTaskLogsCountParams {
    pub historic_external_task_log_query_dto: Option<models::HistoricExternalTaskLogQueryDto>
}


/// struct for typed errors of method [`get_error_details_historic_external_task_log`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetErrorDetailsHistoricExternalTaskLogError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_external_task_log`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricExternalTaskLogError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_external_task_logs`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricExternalTaskLogsError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_external_task_logs_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricExternalTaskLogsCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_historic_external_task_logs`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryHistoricExternalTaskLogsError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_historic_external_task_logs_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryHistoricExternalTaskLogsCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Retrieves the corresponding error details of the passed historic external task log by id.
pub async fn get_error_details_historic_external_task_log(configuration: &configuration::Configuration, params: GetErrorDetailsHistoricExternalTaskLogParams) -> Result<Option<String>, Error<GetErrorDetailsHistoricExternalTaskLogError>> {

    let uri_str = format!("{}/history/external-task-log/{id}/error-details", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        if status == reqwest::StatusCode::NO_CONTENT {
            return Ok(None);
        }
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)).map(Some),
            ContentType::Text => return Ok(Some(content)),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `String`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves a historic external task log by id.
pub async fn get_historic_external_task_log(configuration: &configuration::Configuration, params: GetHistoricExternalTaskLogParams) -> Result<models::HistoricExternalTaskLogDto, Error<GetHistoricExternalTaskLogError>> {

    let uri_str = format!("{}/history/external-task-log/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::HistoricExternalTaskLogDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::HistoricExternalTaskLogDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for historic external task logs that fulfill the given parameters. The size of the result set can be retrieved by using the [Get External Task Log Count](#tag/Historic-External-Task-Log/operation/getHistoricExternalTaskLogsCount) method.
pub async fn get_historic_external_task_logs(configuration: &configuration::Configuration, params: GetHistoricExternalTaskLogsParams) -> Result<Vec<models::HistoricExternalTaskLogDto>, Error<GetHistoricExternalTaskLogsError>> {

    let uri_str = format!("{}/history/external-task-log", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.log_id {
        req_builder = req_builder.query(&[("logId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.external_task_id {
        req_builder = req_builder.query(&[("externalTaskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.topic_name {
        req_builder = req_builder.query(&[("topicName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.worker_id {
        req_builder = req_builder.query(&[("workerId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.error_message {
        req_builder = req_builder.query(&[("errorMessage", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_id_in {
        req_builder = req_builder.query(&[("activityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_instance_id_in {
        req_builder = req_builder.query(&[("activityInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.execution_id_in {
        req_builder = req_builder.query(&[("executionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.priority_lower_than_or_equals {
        req_builder = req_builder.query(&[("priorityLowerThanOrEquals", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.priority_higher_than_or_equals {
        req_builder = req_builder.query(&[("priorityHigherThanOrEquals", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.creation_log {
        req_builder = req_builder.query(&[("creationLog", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.failure_log {
        req_builder = req_builder.query(&[("failureLog", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.success_log {
        req_builder = req_builder.query(&[("successLog", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.deletion_log {
        req_builder = req_builder.query(&[("deletionLog", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.sort_by {
        req_builder = req_builder.query(&[("sortBy", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.sort_order {
        req_builder = req_builder.query(&[("sortOrder", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.first_result {
        req_builder = req_builder.query(&[("firstResult", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.max_results {
        req_builder = req_builder.query(&[("maxResults", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricExternalTaskLogDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricExternalTaskLogDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of historic external task logs that fulfill the given parameters. Takes the same parameters as the [Get External Task Logs](#tag/Historic-External-Task-Log/operation/getHistoricExternalTaskLogs) method.
pub async fn get_historic_external_task_logs_count(configuration: &configuration::Configuration, params: GetHistoricExternalTaskLogsCountParams) -> Result<models::CountResultDto, Error<GetHistoricExternalTaskLogsCountError>> {

    let uri_str = format!("{}/history/external-task-log/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.log_id {
        req_builder = req_builder.query(&[("logId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.external_task_id {
        req_builder = req_builder.query(&[("externalTaskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.topic_name {
        req_builder = req_builder.query(&[("topicName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.worker_id {
        req_builder = req_builder.query(&[("workerId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.error_message {
        req_builder = req_builder.query(&[("errorMessage", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_id_in {
        req_builder = req_builder.query(&[("activityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_instance_id_in {
        req_builder = req_builder.query(&[("activityInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.execution_id_in {
        req_builder = req_builder.query(&[("executionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.priority_lower_than_or_equals {
        req_builder = req_builder.query(&[("priorityLowerThanOrEquals", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.priority_higher_than_or_equals {
        req_builder = req_builder.query(&[("priorityHigherThanOrEquals", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.creation_log {
        req_builder = req_builder.query(&[("creationLog", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.failure_log {
        req_builder = req_builder.query(&[("failureLog", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.success_log {
        req_builder = req_builder.query(&[("successLog", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.deletion_log {
        req_builder = req_builder.query(&[("deletionLog", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::CountResultDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::CountResultDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for historic external task logs that fulfill the given parameters. This method is slightly more powerful than the [Get External Task Logs](#tag/Historic-External-Task-Log/operation/getHistoricExternalTaskLogs) method because it allows filtering by historic external task logs values of the different types `String`, `Number` or `Boolean`.
pub async fn query_historic_external_task_logs(configuration: &configuration::Configuration, params: QueryHistoricExternalTaskLogsParams) -> Result<Vec<models::HistoricExternalTaskLogDto>, Error<QueryHistoricExternalTaskLogsError>> {

    let uri_str = format!("{}/history/external-task-log", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.historic_external_task_log_query_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricExternalTaskLogDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricExternalTaskLogDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of historic external task logs that fulfill the given parameters. This method takes the same message body as the [Get External Task Logs (POST)](#tag/Historic-External-Task-Log/operation/queryHistoricExternalTaskLogs) method and therefore it is slightly more powerful than the [Get External Task Log Count](#tag/Historic-External-Task-Log/operation/getHistoricExternalTaskLogsCount) method.
pub async fn query_historic_external_task_logs_count(configuration: &configuration::Configuration, params: QueryHistoricExternalTaskLogsCountParams) -> Result<models::CountResultDto, Error<QueryHistoricExternalTaskLogsCountError>> {

    let uri_str = format!("{}/history/external-task-log/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.historic_external_task_log_query_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::CountResultDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::CountResultDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}


impl crate::error::ErrorEntity for GetErrorDetailsHistoricExternalTaskLogError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetHistoricExternalTaskLogError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetHistoricExternalTaskLogsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetHistoricExternalTaskLogsCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryHistoricExternalTaskLogsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryHistoricExternalTaskLogsCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}
