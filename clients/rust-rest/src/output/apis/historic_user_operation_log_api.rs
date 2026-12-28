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

/// struct for passing parameters to the method [`clear_annotation_user_operation_log`]
#[derive(Clone, Debug)]
pub struct ClearAnnotationUserOperationLogParams {
    /// The operation id of the operation log to be updated.
    pub operation_id: String
}

impl ClearAnnotationUserOperationLogParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(operation_id: String) -> Self {
        Self { operation_id }
    }
}

/// struct for passing parameters to the method [`query_user_operation_count`]
#[derive(Clone, Debug, Default)]
pub struct QueryUserOperationCountParams {
    /// Filter by deployment id.
    pub deployment_id: Option<String>,
    /// Filter by process definition id.
    pub process_definition_id: Option<String>,
    /// Filter by process definition key.
    pub process_definition_key: Option<String>,
    /// Filter by process instance id.
    pub process_instance_id: Option<String>,
    /// Filter by execution id.
    pub execution_id: Option<String>,
    /// Filter by case definition id.
    pub case_definition_id: Option<String>,
    /// Filter by case instance id.
    pub case_instance_id: Option<String>,
    /// Filter by case execution id.
    pub case_execution_id: Option<String>,
    /// Only include operations on this task.
    pub task_id: Option<String>,
    /// Only include operations on this external task.
    pub external_task_id: Option<String>,
    /// Only include operations on this batch.
    pub batch_id: Option<String>,
    /// Filter by job id.
    pub job_id: Option<String>,
    /// Filter by job definition id.
    pub job_definition_id: Option<String>,
    /// Only include operations of this user.
    pub user_id: Option<String>,
    /// Filter by the id of the operation. This allows fetching of multiple entries which are part of a composite operation.
    pub operation_id: Option<String>,
    /// Filter by the type of the operation like `Claim` or `Delegate`. See the [Javadoc](https://docs.operaton.org/docs/documentation/reference/javadoc/?org/operaton/bpm/engine/history/UserOperationLogEntry.html) for a list of available operation types.
    pub operation_type: Option<String>,
    /// Filter by the type of the entity that was affected by this operation, possible values are `Task`, `Attachment` or `IdentityLink`.
    pub entity_type: Option<String>,
    /// Filter by a comma-separated list of types of the entities that was affected by this operation, possible values are `Task`, `Attachment` or `IdentityLink`.
    pub entity_type_in: Option<String>,
    /// Filter by the category that this operation is associated with, possible values are `TaskWorker`, `Admin` or `Operator`.
    pub category: Option<String>,
    /// Filter by a comma-separated list of categories that this operation is associated with, possible values are `TaskWorker`, `Admin` or `Operator`.
    pub category_in: Option<String>,
    /// Only include operations that changed this property, e.g., `owner` or `assignee`.
    pub property: Option<String>,
    /// Restrict to entries that were created after the given timestamp. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the timestamp must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., 2013-01-23T14:42:45.000+0200.
    pub after_timestamp: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to entries that were created before the given timestamp. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the timestamp must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., 2013-01-23T14:42:45.000+0200.
    pub before_timestamp: Option<chrono::DateTime<chrono::FixedOffset>>
}

/// struct for passing parameters to the method [`query_user_operation_entries`]
#[derive(Clone, Debug, Default)]
pub struct QueryUserOperationEntriesParams {
    /// Filter by deployment id.
    pub deployment_id: Option<String>,
    /// Filter by process definition id.
    pub process_definition_id: Option<String>,
    /// Filter by process definition key.
    pub process_definition_key: Option<String>,
    /// Filter by process instance id.
    pub process_instance_id: Option<String>,
    /// Filter by execution id.
    pub execution_id: Option<String>,
    /// Filter by case definition id.
    pub case_definition_id: Option<String>,
    /// Filter by case instance id.
    pub case_instance_id: Option<String>,
    /// Filter by case execution id.
    pub case_execution_id: Option<String>,
    /// Only include operations on this task.
    pub task_id: Option<String>,
    /// Only include operations on this external task.
    pub external_task_id: Option<String>,
    /// Only include operations on this batch.
    pub batch_id: Option<String>,
    /// Filter by job id.
    pub job_id: Option<String>,
    /// Filter by job definition id.
    pub job_definition_id: Option<String>,
    /// Only include operations of this user.
    pub user_id: Option<String>,
    /// Filter by the id of the operation. This allows fetching of multiple entries which are part of a composite operation.
    pub operation_id: Option<String>,
    /// Filter by the type of the operation like `Claim` or `Delegate`. See the [Javadoc](https://docs.operaton.org/docs/documentation/reference/javadoc/?org/operaton/bpm/engine/history/UserOperationLogEntry.html) for a list of available operation types.
    pub operation_type: Option<String>,
    /// Filter by the type of the entity that was affected by this operation, possible values are `Task`, `Attachment` or `IdentityLink`.
    pub entity_type: Option<String>,
    /// Filter by a comma-separated list of types of the entities that was affected by this operation, possible values are `Task`, `Attachment` or `IdentityLink`.
    pub entity_type_in: Option<String>,
    /// Filter by the category that this operation is associated with, possible values are `TaskWorker`, `Admin` or `Operator`.
    pub category: Option<String>,
    /// Filter by a comma-separated list of categories that this operation is associated with, possible values are `TaskWorker`, `Admin` or `Operator`.
    pub category_in: Option<String>,
    /// Only include operations that changed this property, e.g., `owner` or `assignee`.
    pub property: Option<String>,
    /// Restrict to entries that were created after the given timestamp. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the timestamp must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., 2013-01-23T14:42:45.000+0200.
    pub after_timestamp: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to entries that were created before the given timestamp. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the timestamp must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., 2013-01-23T14:42:45.000+0200.
    pub before_timestamp: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Sort the results lexicographically by a given criterion. Must be used in conjunction with the sortOrder parameter.
    pub sort_by: Option<String>,
    /// Sort the results in a given order. Values may be asc for ascending order or desc for descending order. Must be used in conjunction with the sortBy parameter.
    pub sort_order: Option<String>,
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>
}

/// struct for passing parameters to the method [`set_annotation_user_operation_log`]
#[derive(Clone, Debug)]
pub struct SetAnnotationUserOperationLogParams {
    /// The operation id of the operation log to be updated.
    pub operation_id: String,
    pub annotation_dto: Option<models::AnnotationDto>
}

impl SetAnnotationUserOperationLogParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(operation_id: String) -> Self {
        Self { operation_id, annotation_dto: None }
    }
}


/// struct for typed errors of method [`clear_annotation_user_operation_log`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum ClearAnnotationUserOperationLogError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_user_operation_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryUserOperationCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_user_operation_entries`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryUserOperationEntriesError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`set_annotation_user_operation_log`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SetAnnotationUserOperationLogError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Clear the annotation which was previously set for auditing reasons.
pub async fn clear_annotation_user_operation_log(configuration: &configuration::Configuration, params: ClearAnnotationUserOperationLogParams) -> Result<(), Error<ClearAnnotationUserOperationLogError>> {

    let uri_str = format!("{}/history/user-operation/{operationId}/clear-annotation", configuration.base_path, operationId=crate::apis::path_segment(&params.operation_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of user operation log entries that fulfill the given parameters. Takes the same parameters as the [Get User Operation Log (Historic)](#tag/Historic-User-Operation-Log/operation/queryUserOperationEntries) method.
pub async fn query_user_operation_count(configuration: &configuration::Configuration, params: QueryUserOperationCountParams) -> Result<models::CountResultDto, Error<QueryUserOperationCountError>> {

    let uri_str = format!("{}/history/user-operation/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.deployment_id {
        req_builder = req_builder.query(&[("deploymentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_definition_id {
        req_builder = req_builder.query(&[("caseDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_execution_id {
        req_builder = req_builder.query(&[("caseExecutionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_id {
        req_builder = req_builder.query(&[("taskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.external_task_id {
        req_builder = req_builder.query(&[("externalTaskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.batch_id {
        req_builder = req_builder.query(&[("batchId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.job_id {
        req_builder = req_builder.query(&[("jobId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.job_definition_id {
        req_builder = req_builder.query(&[("jobDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.user_id {
        req_builder = req_builder.query(&[("userId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.operation_id {
        req_builder = req_builder.query(&[("operationId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.operation_type {
        req_builder = req_builder.query(&[("operationType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.entity_type {
        req_builder = req_builder.query(&[("entityType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.entity_type_in {
        req_builder = req_builder.query(&[("entityTypeIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.category {
        req_builder = req_builder.query(&[("category", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.category_in {
        req_builder = req_builder.query(&[("categoryIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.property {
        req_builder = req_builder.query(&[("property", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.after_timestamp {
        req_builder = req_builder.query(&[("afterTimestamp", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.before_timestamp {
        req_builder = req_builder.query(&[("beforeTimestamp", &crate::dates::format_date(param_value)?)]);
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

/// Queries for user operation log entries that fulfill the given parameters. The size of the result set can be retrieved by using the [Get User Operation Log Count](#tag/Historic-User-Operation-Log/operation/queryUserOperationCount) method.  Note that the properties of operation log entries are interpreted as restrictions on the entities they apply to. That means, if a single process instance is updated, the field `processInstanceId` is populated. If a single operation updates all process instances of the same process definition, the field `processInstanceId` is `null` (a `null` restriction is viewed as a wildcard, i.e., matches a process instance with any id) and the field `processDefinitionId` is populated. This way, which entities were changed by a user operation can easily be reconstructed.
pub async fn query_user_operation_entries(configuration: &configuration::Configuration, params: QueryUserOperationEntriesParams) -> Result<Vec<models::UserOperationLogEntryDto>, Error<QueryUserOperationEntriesError>> {

    let uri_str = format!("{}/history/user-operation", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.deployment_id {
        req_builder = req_builder.query(&[("deploymentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_definition_id {
        req_builder = req_builder.query(&[("caseDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_execution_id {
        req_builder = req_builder.query(&[("caseExecutionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_id {
        req_builder = req_builder.query(&[("taskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.external_task_id {
        req_builder = req_builder.query(&[("externalTaskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.batch_id {
        req_builder = req_builder.query(&[("batchId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.job_id {
        req_builder = req_builder.query(&[("jobId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.job_definition_id {
        req_builder = req_builder.query(&[("jobDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.user_id {
        req_builder = req_builder.query(&[("userId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.operation_id {
        req_builder = req_builder.query(&[("operationId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.operation_type {
        req_builder = req_builder.query(&[("operationType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.entity_type {
        req_builder = req_builder.query(&[("entityType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.entity_type_in {
        req_builder = req_builder.query(&[("entityTypeIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.category {
        req_builder = req_builder.query(&[("category", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.category_in {
        req_builder = req_builder.query(&[("categoryIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.property {
        req_builder = req_builder.query(&[("property", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.after_timestamp {
        req_builder = req_builder.query(&[("afterTimestamp", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.before_timestamp {
        req_builder = req_builder.query(&[("beforeTimestamp", &crate::dates::format_date(param_value)?)]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::UserOperationLogEntryDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::UserOperationLogEntryDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Set an annotation for auditing reasons.
pub async fn set_annotation_user_operation_log(configuration: &configuration::Configuration, params: SetAnnotationUserOperationLogParams) -> Result<(), Error<SetAnnotationUserOperationLogError>> {

    let uri_str = format!("{}/history/user-operation/{operationId}/set-annotation", configuration.base_path, operationId=crate::apis::path_segment(&params.operation_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.annotation_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        Err(crate::http::error_response(resp).await)
    }
}


impl crate::error::ErrorEntity for ClearAnnotationUserOperationLogError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryUserOperationCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryUserOperationEntriesError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SetAnnotationUserOperationLogError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}
