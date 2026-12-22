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

/// struct for passing parameters to the method [`get_historic_job_log`]
#[derive(Clone, Debug)]
pub struct GetHistoricJobLogParams {
    /// The id of the log entry.
    pub id: String
}

impl GetHistoricJobLogParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_historic_job_logs`]
#[derive(Clone, Debug, Default)]
pub struct GetHistoricJobLogsParams {
    /// Filter by historic job log id.
    pub log_id: Option<String>,
    /// Filter by job id.
    pub job_id: Option<String>,
    /// Filter by job exception message.
    pub job_exception_message: Option<String>,
    /// Filter by job definition id.
    pub job_definition_id: Option<String>,
    /// Filter by job definition type. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/the-job-executor/#job-creation) for more information about job definition types.
    pub job_definition_type: Option<String>,
    /// Filter by job definition configuration.
    pub job_definition_configuration: Option<String>,
    /// Only include historic job logs which belong to one of the passed activity ids.
    pub activity_id_in: Option<String>,
    /// Only include historic job logs which belong to failures of one of the passed activity ids.
    pub failed_activity_id_in: Option<String>,
    /// Only include historic job logs which belong to one of the passed execution ids.
    pub execution_id_in: Option<String>,
    /// Filter by process instance id.
    pub process_instance_id: Option<String>,
    /// Filter by process definition id.
    pub process_definition_id: Option<String>,
    /// Filter by process definition key.
    pub process_definition_key: Option<String>,
    /// Filter by deployment id.
    pub deployment_id: Option<String>,
    /// Only include historic job log entries which belong to one of the passed and comma- separated tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include historic job log entries that belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Filter by hostname.
    pub hostname: Option<String>,
    /// Only include logs for which the associated job had a priority lower than or equal to the given value. Value must be a valid `long` value.
    pub job_priority_lower_than_or_equals: Option<i64>,
    /// Only include logs for which the associated job had a priority higher than or equal to the given value. Value must be a valid `long` value.
    pub job_priority_higher_than_or_equals: Option<i64>,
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

/// struct for passing parameters to the method [`get_historic_job_logs_count`]
#[derive(Clone, Debug, Default)]
pub struct GetHistoricJobLogsCountParams {
    /// Filter by historic job log id.
    pub log_id: Option<String>,
    /// Filter by job id.
    pub job_id: Option<String>,
    /// Filter by job exception message.
    pub job_exception_message: Option<String>,
    /// Filter by job definition id.
    pub job_definition_id: Option<String>,
    /// Filter by job definition type. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/the-job-executor/#job-creation) for more information about job definition types.
    pub job_definition_type: Option<String>,
    /// Filter by job definition configuration.
    pub job_definition_configuration: Option<String>,
    /// Only include historic job logs which belong to one of the passed activity ids.
    pub activity_id_in: Option<String>,
    /// Only include historic job logs which belong to failures of one of the passed activity ids.
    pub failed_activity_id_in: Option<String>,
    /// Only include historic job logs which belong to one of the passed execution ids.
    pub execution_id_in: Option<String>,
    /// Filter by process instance id.
    pub process_instance_id: Option<String>,
    /// Filter by process definition id.
    pub process_definition_id: Option<String>,
    /// Filter by process definition key.
    pub process_definition_key: Option<String>,
    /// Filter by deployment id.
    pub deployment_id: Option<String>,
    /// Only include historic job log entries which belong to one of the passed and comma- separated tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include historic job log entries that belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Filter by hostname.
    pub hostname: Option<String>,
    /// Only include logs for which the associated job had a priority lower than or equal to the given value. Value must be a valid `long` value.
    pub job_priority_lower_than_or_equals: Option<i64>,
    /// Only include logs for which the associated job had a priority higher than or equal to the given value. Value must be a valid `long` value.
    pub job_priority_higher_than_or_equals: Option<i64>,
    /// Only include creation logs. Value may only be `true`, as `false` is the default behavior.
    pub creation_log: Option<bool>,
    /// Only include failure logs. Value may only be `true`, as `false` is the default behavior.
    pub failure_log: Option<bool>,
    /// Only include success logs. Value may only be `true`, as `false` is the default behavior.
    pub success_log: Option<bool>,
    /// Only include deletion logs. Value may only be `true`, as `false` is the default behavior.
    pub deletion_log: Option<bool>
}

/// struct for passing parameters to the method [`get_stacktrace_historic_job_log`]
#[derive(Clone, Debug)]
pub struct GetStacktraceHistoricJobLogParams {
    /// The id of the historic job log to get the exception stacktrace for.
    pub id: String
}

impl GetStacktraceHistoricJobLogParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`query_historic_job_logs`]
#[derive(Clone, Debug, Default)]
pub struct QueryHistoricJobLogsParams {
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>,
    pub historic_job_log_query_dto: Option<models::HistoricJobLogQueryDto>
}

/// struct for passing parameters to the method [`query_historic_job_logs_count`]
#[derive(Clone, Debug, Default)]
pub struct QueryHistoricJobLogsCountParams {
    pub historic_job_log_query_dto: Option<models::HistoricJobLogQueryDto>
}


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
pub async fn get_historic_job_log(configuration: &configuration::Configuration, params: GetHistoricJobLogParams) -> Result<models::HistoricJobLogDto, Error<GetHistoricJobLogError>> {

    let uri_str = format!("{}/history/job-log/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::HistoricJobLogDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::HistoricJobLogDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for historic job logs that fulfill the given parameters. The size of the result set can be retrieved by using the [Get Job Log Count](#tag/Historic-Job-Log/operation/getHistoricJobLogsCount) method.
pub async fn get_historic_job_logs(configuration: &configuration::Configuration, params: GetHistoricJobLogsParams) -> Result<Vec<models::HistoricJobLogDto>, Error<GetHistoricJobLogsError>> {

    let uri_str = format!("{}/history/job-log", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.log_id {
        req_builder = req_builder.query(&[("logId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.job_id {
        req_builder = req_builder.query(&[("jobId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.job_exception_message {
        req_builder = req_builder.query(&[("jobExceptionMessage", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.job_definition_id {
        req_builder = req_builder.query(&[("jobDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.job_definition_type {
        req_builder = req_builder.query(&[("jobDefinitionType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.job_definition_configuration {
        req_builder = req_builder.query(&[("jobDefinitionConfiguration", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_id_in {
        req_builder = req_builder.query(&[("activityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.failed_activity_id_in {
        req_builder = req_builder.query(&[("failedActivityIdIn", &param_value.to_string())]);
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
    if let Some(ref param_value) = params.deployment_id {
        req_builder = req_builder.query(&[("deploymentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.hostname {
        req_builder = req_builder.query(&[("hostname", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.job_priority_lower_than_or_equals {
        req_builder = req_builder.query(&[("jobPriorityLowerThanOrEquals", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.job_priority_higher_than_or_equals {
        req_builder = req_builder.query(&[("jobPriorityHigherThanOrEquals", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricJobLogDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricJobLogDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of historic job logs that fulfill the given parameters. Takes the same parameters as the [Get Job Logs](#tag/Historic-Job-Log/operation/getHistoricJobLogs) method.
pub async fn get_historic_job_logs_count(configuration: &configuration::Configuration, params: GetHistoricJobLogsCountParams) -> Result<models::CountResultDto, Error<GetHistoricJobLogsCountError>> {

    let uri_str = format!("{}/history/job-log/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.log_id {
        req_builder = req_builder.query(&[("logId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.job_id {
        req_builder = req_builder.query(&[("jobId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.job_exception_message {
        req_builder = req_builder.query(&[("jobExceptionMessage", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.job_definition_id {
        req_builder = req_builder.query(&[("jobDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.job_definition_type {
        req_builder = req_builder.query(&[("jobDefinitionType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.job_definition_configuration {
        req_builder = req_builder.query(&[("jobDefinitionConfiguration", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_id_in {
        req_builder = req_builder.query(&[("activityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.failed_activity_id_in {
        req_builder = req_builder.query(&[("failedActivityIdIn", &param_value.to_string())]);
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
    if let Some(ref param_value) = params.deployment_id {
        req_builder = req_builder.query(&[("deploymentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.hostname {
        req_builder = req_builder.query(&[("hostname", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.job_priority_lower_than_or_equals {
        req_builder = req_builder.query(&[("jobPriorityLowerThanOrEquals", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.job_priority_higher_than_or_equals {
        req_builder = req_builder.query(&[("jobPriorityHigherThanOrEquals", &param_value.to_string())]);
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

/// Retrieves the corresponding exception stacktrace to the passed historic job log by id.
pub async fn get_stacktrace_historic_job_log(configuration: &configuration::Configuration, params: GetStacktraceHistoricJobLogParams) -> Result<Option<String>, Error<GetStacktraceHistoricJobLogError>> {

    let uri_str = format!("{}/history/job-log/{id}/stacktrace", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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

/// Queries for historic job logs that fulfill the given parameters. This method is slightly more powerful than the [Get Job Logs](#tag/Historic-Job-Log/operation/getHistoricJobLogs) method because it allows filtering by historic job logs values of the different types `String`, `Number` or `Boolean`.
pub async fn query_historic_job_logs(configuration: &configuration::Configuration, params: QueryHistoricJobLogsParams) -> Result<Vec<models::HistoricJobLogDto>, Error<QueryHistoricJobLogsError>> {

    let uri_str = format!("{}/history/job-log", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref param_value) = params.first_result {
        req_builder = req_builder.query(&[("firstResult", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.max_results {
        req_builder = req_builder.query(&[("maxResults", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.historic_job_log_query_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricJobLogDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricJobLogDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of historic job logs that fulfill the given parameters. This method takes the same message body as the [Get Job Logs (POST)](#tag/Historic-Job-Log/operation/queryHistoricJobLogs) method and therefore it is slightly more powerful than the [Get Job Log Count](#tag/Historic-Job-Log/operation/getHistoricJobLogsCount) method.
pub async fn query_historic_job_logs_count(configuration: &configuration::Configuration, params: QueryHistoricJobLogsCountParams) -> Result<models::CountResultDto, Error<QueryHistoricJobLogsCountError>> {

    let uri_str = format!("{}/history/job-log/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.historic_job_log_query_dto);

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


impl crate::error::ErrorEntity for GetHistoricJobLogError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetHistoricJobLogsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetHistoricJobLogsCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetStacktraceHistoricJobLogError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryHistoricJobLogsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryHistoricJobLogsCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}
