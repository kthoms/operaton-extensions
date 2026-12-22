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

/// struct for passing parameters to the method [`complete_external_task_resource`]
#[derive(Clone, Debug)]
pub struct CompleteExternalTaskResourceParams {
    /// The id of the task to complete.
    pub id: String,
    pub complete_external_task_dto: Option<models::CompleteExternalTaskDto>
}

impl CompleteExternalTaskResourceParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, complete_external_task_dto: None }
    }
}

/// struct for passing parameters to the method [`extend_lock`]
#[derive(Clone, Debug)]
pub struct ExtendLockParams {
    /// The id of the external task.
    pub id: String,
    pub extend_lock_on_external_task_dto: Option<models::ExtendLockOnExternalTaskDto>
}

impl ExtendLockParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, extend_lock_on_external_task_dto: None }
    }
}

/// struct for passing parameters to the method [`fetch_and_lock`]
#[derive(Clone, Debug, Default)]
pub struct FetchAndLockParams {
    pub fetch_external_tasks_dto: Option<models::FetchExternalTasksDto>
}

/// struct for passing parameters to the method [`get_external_task`]
#[derive(Clone, Debug)]
pub struct GetExternalTaskParams {
    /// The id of the external task to be retrieved.
    pub id: String
}

impl GetExternalTaskParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_external_task_error_details`]
#[derive(Clone, Debug)]
pub struct GetExternalTaskErrorDetailsParams {
    /// The id of the external task for which the error details should be retrieved.
    pub id: String
}

impl GetExternalTaskErrorDetailsParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_external_tasks`]
#[derive(Clone, Debug, Default)]
pub struct GetExternalTasksParams {
    /// Filter by an external task's id.
    pub external_task_id: Option<String>,
    /// Filter by the comma-separated list of external task ids.
    pub external_task_id_in: Option<String>,
    /// Filter by an external task topic.
    pub topic_name: Option<String>,
    /// Filter by the id of the worker that the task was most recently locked by.
    pub worker_id: Option<String>,
    /// Only include external tasks that are currently locked (i.e., they have a lock time and it has not expired). Value may only be `true`, as `false` matches any external task.
    pub locked: Option<bool>,
    /// Only include external tasks that are currently not locked (i.e., they have no lock or it has expired). Value may only be `true`, as `false` matches any external task.
    pub not_locked: Option<bool>,
    /// Only include external tasks that have a positive (&gt; 0) number of retries (or `null`). Value may only be `true`, as `false` matches any external task.
    pub with_retries_left: Option<bool>,
    /// Only include external tasks that have 0 retries. Value may only be `true`, as `false` matches any external task.
    pub no_retries_left: Option<bool>,
    /// Restrict to external tasks that have a lock that expires after a given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub lock_expiration_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to external tasks that have a lock that expires before a given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub lock_expiration_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Filter by the id of the activity that an external task is created for.
    pub activity_id: Option<String>,
    /// Filter by the comma-separated list of ids of the activities that an external task is created for.
    pub activity_id_in: Option<String>,
    /// Filter by the id of the execution that an external task belongs to.
    pub execution_id: Option<String>,
    /// Filter by the id of the process instance that an external task belongs to.
    pub process_instance_id: Option<String>,
    /// Filter by a comma-separated list of process instance ids that an external task may belong to.
    pub process_instance_id_in: Option<String>,
    /// Filter by the id of the process definition that an external task belongs to.
    pub process_definition_id: Option<String>,
    /// Filter by a comma-separated list of tenant ids. An external task must have one of the given tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include active tasks. Value may only be `true`, as `false` matches any external task.
    pub active: Option<bool>,
    /// Only include suspended tasks. Value may only be `true`, as `false` matches any external task.
    pub suspended: Option<bool>,
    /// Only include jobs with a priority higher than or equal to the given value. Value must be a valid `long` value.
    pub priority_higher_than_or_equals: Option<i64>,
    /// Only include jobs with a priority lower than or equal to the given value. Value must be a valid `long` value.
    pub priority_lower_than_or_equals: Option<i64>,
    /// Restrict to tasks that belong to a process definition with the given key.
    pub process_definition_key: Option<String>,
    /// Restrict to tasks that belong to a process definition with one of the given keys. The keys need to be in a comma-separated list.
    pub process_definition_key_in: Option<String>,
    /// Restrict to tasks that belong to a process definition with the given name.
    pub process_definition_name: Option<String>,
    /// Restrict to tasks that have a process definition name that has the parameter value as a substring.
    pub process_definition_name_like: Option<String>,
    /// Match all variable names in this query case-insensitively. If set `variableName` and `variablename` are treated as equal.
    pub variable_names_ignore_case: Option<bool>,
    /// Match all variable values in this query case-insensitively. If set `variableValue` and `variablevalue` are treated as equal.
    pub variable_values_ignore_case: Option<bool>,
    /// Only include tasks that belong to process instances that have variables with certain values. Variable filtering expressions are comma-separated and are structured as follows:  A valid parameter value has the form `key_operator_value`. `key` is the variable name, `operator` is the comparison operator to be used and `value` the variable value.  **Note**: Values are always treated as String objects on server side.  Valid `operator` values are: `eq` - equal to; `neq` - not equal to; `gt` - greater than; `gteq` - greater than or equal to; `lt` - lower than; `lteq` - lower than or equal to; `like`; `notLike`. `key` and `value` may not contain underscore or comma characters.
    pub process_variables: Option<String>,
    /// Sort the results lexicographically by a given criterion. Must be used in conjunction with the sortOrder parameter.
    pub sort_by: Option<String>,
    /// Sort the results in a given order. Values may be asc for ascending order or desc for descending order. Must be used in conjunction with the sortBy parameter.
    pub sort_order: Option<String>,
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>
}

/// struct for passing parameters to the method [`get_external_tasks_count`]
#[derive(Clone, Debug, Default)]
pub struct GetExternalTasksCountParams {
    /// Filter by an external task's id.
    pub external_task_id: Option<String>,
    /// Filter by the comma-separated list of external task ids.
    pub external_task_id_in: Option<String>,
    /// Filter by an external task topic.
    pub topic_name: Option<String>,
    /// Filter by the id of the worker that the task was most recently locked by.
    pub worker_id: Option<String>,
    /// Only include external tasks that are currently locked (i.e., they have a lock time and it has not expired). Value may only be `true`, as `false` matches any external task.
    pub locked: Option<bool>,
    /// Only include external tasks that are currently not locked (i.e., they have no lock or it has expired). Value may only be `true`, as `false` matches any external task.
    pub not_locked: Option<bool>,
    /// Only include external tasks that have a positive (&gt; 0) number of retries (or `null`). Value may only be `true`, as `false` matches any external task.
    pub with_retries_left: Option<bool>,
    /// Only include external tasks that have 0 retries. Value may only be `true`, as `false` matches any external task.
    pub no_retries_left: Option<bool>,
    /// Restrict to external tasks that have a lock that expires after a given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub lock_expiration_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to external tasks that have a lock that expires before a given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub lock_expiration_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Filter by the id of the activity that an external task is created for.
    pub activity_id: Option<String>,
    /// Filter by the comma-separated list of ids of the activities that an external task is created for.
    pub activity_id_in: Option<String>,
    /// Filter by the id of the execution that an external task belongs to.
    pub execution_id: Option<String>,
    /// Filter by the id of the process instance that an external task belongs to.
    pub process_instance_id: Option<String>,
    /// Filter by a comma-separated list of process instance ids that an external task may belong to.
    pub process_instance_id_in: Option<String>,
    /// Filter by the id of the process definition that an external task belongs to.
    pub process_definition_id: Option<String>,
    /// Filter by a comma-separated list of tenant ids. An external task must have one of the given tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include active tasks. Value may only be `true`, as `false` matches any external task.
    pub active: Option<bool>,
    /// Only include suspended tasks. Value may only be `true`, as `false` matches any external task.
    pub suspended: Option<bool>,
    /// Only include jobs with a priority higher than or equal to the given value. Value must be a valid `long` value.
    pub priority_higher_than_or_equals: Option<i64>,
    /// Only include jobs with a priority lower than or equal to the given value. Value must be a valid `long` value.
    pub priority_lower_than_or_equals: Option<i64>,
    /// Restrict to tasks that belong to a process definition with the given key.
    pub process_definition_key: Option<String>,
    /// Restrict to tasks that belong to a process definition with one of the given keys. The keys need to be in a comma-separated list.
    pub process_definition_key_in: Option<String>,
    /// Restrict to tasks that belong to a process definition with the given name.
    pub process_definition_name: Option<String>,
    /// Restrict to tasks that have a process definition name that has the parameter value as a substring.
    pub process_definition_name_like: Option<String>,
    /// Match all variable names in this query case-insensitively. If set `variableName` and `variablename` are treated as equal.
    pub variable_names_ignore_case: Option<bool>,
    /// Match all variable values in this query case-insensitively. If set `variableValue` and `variablevalue` are treated as equal.
    pub variable_values_ignore_case: Option<bool>,
    /// Only include tasks that belong to process instances that have variables with certain values. Variable filtering expressions are comma-separated and are structured as follows:  A valid parameter value has the form `key_operator_value`. `key` is the variable name, `operator` is the comparison operator to be used and `value` the variable value.  **Note**: Values are always treated as String objects on server side.  Valid `operator` values are: `eq` - equal to; `neq` - not equal to; `gt` - greater than; `gteq` - greater than or equal to; `lt` - lower than; `lteq` - lower than or equal to; `like`; `notLike`. `key` and `value` may not contain underscore or comma characters.
    pub process_variables: Option<String>
}

/// struct for passing parameters to the method [`get_topic_names`]
#[derive(Clone, Debug, Default)]
pub struct GetTopicNamesParams {
    /// Only include external tasks that are currently locked (i.e., they have a lock time and it has not expired). Value may only be `true`, as `false` matches any external task.
    pub with_locked_tasks: Option<bool>,
    /// Only include external tasks that are currently not locked (i.e., they have no lock or it has expired). Value may only be `true`, as `false` matches any external task.
    pub with_unlocked_tasks: Option<bool>,
    /// Only include external tasks that have a positive (&gt; 0) number of retries (or `null`). Value may only be `true`, as `false` matches any external task.
    pub with_retries_left: Option<bool>
}

/// struct for passing parameters to the method [`handle_external_task_bpmn_error`]
#[derive(Clone, Debug)]
pub struct HandleExternalTaskBpmnErrorParams {
    /// The id of the external task in which context a BPMN error is reported.
    pub id: String,
    pub external_task_bpmn_error: Option<models::ExternalTaskBpmnError>
}

impl HandleExternalTaskBpmnErrorParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, external_task_bpmn_error: None }
    }
}

/// struct for passing parameters to the method [`handle_failure`]
#[derive(Clone, Debug)]
pub struct HandleFailureParams {
    /// The id of the external task to report a failure for.
    pub id: String,
    pub external_task_failure_dto: Option<models::ExternalTaskFailureDto>
}

impl HandleFailureParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, external_task_failure_dto: None }
    }
}

/// struct for passing parameters to the method [`lock`]
#[derive(Clone, Debug)]
pub struct LockParams {
    /// The id of the external task.
    pub id: String,
    pub lock_external_task_dto: Option<models::LockExternalTaskDto>
}

impl LockParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, lock_external_task_dto: None }
    }
}

/// struct for passing parameters to the method [`query_external_tasks`]
#[derive(Clone, Debug, Default)]
pub struct QueryExternalTasksParams {
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>,
    pub external_task_query_dto: Option<models::ExternalTaskQueryDto>
}

/// struct for passing parameters to the method [`query_external_tasks_count`]
#[derive(Clone, Debug, Default)]
pub struct QueryExternalTasksCountParams {
    pub external_task_query_dto: Option<models::ExternalTaskQueryDto>
}

/// struct for passing parameters to the method [`set_external_task_resource_priority`]
#[derive(Clone, Debug)]
pub struct SetExternalTaskResourcePriorityParams {
    /// The id of the external task to set the priority for.
    pub id: String,
    pub priority_dto: Option<models::PriorityDto>
}

impl SetExternalTaskResourcePriorityParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, priority_dto: None }
    }
}

/// struct for passing parameters to the method [`set_external_task_resource_retries`]
#[derive(Clone, Debug)]
pub struct SetExternalTaskResourceRetriesParams {
    /// The id of the external task to set the number of retries for.
    pub id: String,
    pub retries_dto: Option<models::RetriesDto>
}

impl SetExternalTaskResourceRetriesParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, retries_dto: None }
    }
}

/// struct for passing parameters to the method [`set_external_task_retries`]
#[derive(Clone, Debug, Default)]
pub struct SetExternalTaskRetriesParams {
    pub set_retries_for_external_tasks_dto: Option<models::SetRetriesForExternalTasksDto>
}

/// struct for passing parameters to the method [`set_external_task_retries_async_operation`]
#[derive(Clone, Debug, Default)]
pub struct SetExternalTaskRetriesAsyncOperationParams {
    pub set_retries_for_external_tasks_dto: Option<models::SetRetriesForExternalTasksDto>
}

/// struct for passing parameters to the method [`unlock`]
#[derive(Clone, Debug)]
pub struct UnlockParams {
    /// The id of the external task to unlock.
    pub id: String
}

impl UnlockParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}


/// struct for typed errors of method [`complete_external_task_resource`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum CompleteExternalTaskResourceError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`extend_lock`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum ExtendLockError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`fetch_and_lock`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum FetchAndLockError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_external_task`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetExternalTaskError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_external_task_error_details`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetExternalTaskErrorDetailsError {
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_external_tasks`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetExternalTasksError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_external_tasks_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetExternalTasksCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_topic_names`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetTopicNamesError {
    Status400(serde_json::Value),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`handle_external_task_bpmn_error`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum HandleExternalTaskBpmnErrorError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`handle_failure`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum HandleFailureError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`lock`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum LockError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_external_tasks`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryExternalTasksError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_external_tasks_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryExternalTasksCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`set_external_task_resource_priority`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SetExternalTaskResourcePriorityError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`set_external_task_resource_retries`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SetExternalTaskResourceRetriesError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`set_external_task_retries`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SetExternalTaskRetriesError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`set_external_task_retries_async_operation`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SetExternalTaskRetriesAsyncOperationError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`unlock`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum UnlockError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Completes an external task by id and updates process variables.
pub async fn complete_external_task_resource(configuration: &configuration::Configuration, params: CompleteExternalTaskResourceParams) -> Result<(), Error<CompleteExternalTaskResourceError>> {

    let uri_str = format!("{}/external-task/{id}/complete", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.complete_external_task_dto);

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

/// Extends the timeout of the lock by a given amount of time.
pub async fn extend_lock(configuration: &configuration::Configuration, params: ExtendLockParams) -> Result<(), Error<ExtendLockError>> {

    let uri_str = format!("{}/external-task/{id}/extendLock", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.extend_lock_on_external_task_dto);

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

/// Fetches and locks a specific number of external tasks for execution by a worker. Query can be restricted to specific task topics and for each task topic an individual lock time can be provided.
pub async fn fetch_and_lock(configuration: &configuration::Configuration, params: FetchAndLockParams) -> Result<Vec<models::LockedExternalTaskDto>, Error<FetchAndLockError>> {

    let uri_str = format!("{}/external-task/fetchAndLock", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.fetch_external_tasks_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::LockedExternalTaskDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::LockedExternalTaskDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves an external task by id, corresponding to the `ExternalTask` interface in the engine.
pub async fn get_external_task(configuration: &configuration::Configuration, params: GetExternalTaskParams) -> Result<models::ExternalTaskDto, Error<GetExternalTaskError>> {

    let uri_str = format!("{}/external-task/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ExternalTaskDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ExternalTaskDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the error details in the context of a running external task by id.
pub async fn get_external_task_error_details(configuration: &configuration::Configuration, params: GetExternalTaskErrorDetailsParams) -> Result<Option<String>, Error<GetExternalTaskErrorDetailsError>> {

    let uri_str = format!("{}/external-task/{id}/errorDetails", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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

/// Queries for the external tasks that fulfill given parameters. Parameters may be static as well as dynamic runtime properties of executions. The size of the result set can be retrieved by using the [Get External Task Count](#tag/External-Task/operation/getExternalTasksCount) method.
pub async fn get_external_tasks(configuration: &configuration::Configuration, params: GetExternalTasksParams) -> Result<Vec<models::ExternalTaskDto>, Error<GetExternalTasksError>> {

    let uri_str = format!("{}/external-task", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.external_task_id {
        req_builder = req_builder.query(&[("externalTaskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.external_task_id_in {
        req_builder = req_builder.query(&[("externalTaskIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.topic_name {
        req_builder = req_builder.query(&[("topicName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.worker_id {
        req_builder = req_builder.query(&[("workerId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.locked {
        req_builder = req_builder.query(&[("locked", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.not_locked {
        req_builder = req_builder.query(&[("notLocked", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_retries_left {
        req_builder = req_builder.query(&[("withRetriesLeft", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.no_retries_left {
        req_builder = req_builder.query(&[("noRetriesLeft", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.lock_expiration_after {
        req_builder = req_builder.query(&[("lockExpirationAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.lock_expiration_before {
        req_builder = req_builder.query(&[("lockExpirationBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.activity_id {
        req_builder = req_builder.query(&[("activityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_id_in {
        req_builder = req_builder.query(&[("activityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id_in {
        req_builder = req_builder.query(&[("processInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.active {
        req_builder = req_builder.query(&[("active", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.suspended {
        req_builder = req_builder.query(&[("suspended", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.priority_higher_than_or_equals {
        req_builder = req_builder.query(&[("priorityHigherThanOrEquals", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.priority_lower_than_or_equals {
        req_builder = req_builder.query(&[("priorityLowerThanOrEquals", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key_in {
        req_builder = req_builder.query(&[("processDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_name {
        req_builder = req_builder.query(&[("processDefinitionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_name_like {
        req_builder = req_builder.query(&[("processDefinitionNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_names_ignore_case {
        req_builder = req_builder.query(&[("variableNamesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_values_ignore_case {
        req_builder = req_builder.query(&[("variableValuesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_variables {
        req_builder = req_builder.query(&[("processVariables", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::ExternalTaskDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::ExternalTaskDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of external tasks that fulfill given parameters. Takes the same parameters as the [Get External Tasks](#tag/External-Task/operation/getExternalTasks) method.
pub async fn get_external_tasks_count(configuration: &configuration::Configuration, params: GetExternalTasksCountParams) -> Result<models::CountResultDto, Error<GetExternalTasksCountError>> {

    let uri_str = format!("{}/external-task/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.external_task_id {
        req_builder = req_builder.query(&[("externalTaskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.external_task_id_in {
        req_builder = req_builder.query(&[("externalTaskIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.topic_name {
        req_builder = req_builder.query(&[("topicName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.worker_id {
        req_builder = req_builder.query(&[("workerId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.locked {
        req_builder = req_builder.query(&[("locked", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.not_locked {
        req_builder = req_builder.query(&[("notLocked", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_retries_left {
        req_builder = req_builder.query(&[("withRetriesLeft", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.no_retries_left {
        req_builder = req_builder.query(&[("noRetriesLeft", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.lock_expiration_after {
        req_builder = req_builder.query(&[("lockExpirationAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.lock_expiration_before {
        req_builder = req_builder.query(&[("lockExpirationBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.activity_id {
        req_builder = req_builder.query(&[("activityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_id_in {
        req_builder = req_builder.query(&[("activityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id_in {
        req_builder = req_builder.query(&[("processInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.active {
        req_builder = req_builder.query(&[("active", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.suspended {
        req_builder = req_builder.query(&[("suspended", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.priority_higher_than_or_equals {
        req_builder = req_builder.query(&[("priorityHigherThanOrEquals", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.priority_lower_than_or_equals {
        req_builder = req_builder.query(&[("priorityLowerThanOrEquals", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key_in {
        req_builder = req_builder.query(&[("processDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_name {
        req_builder = req_builder.query(&[("processDefinitionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_name_like {
        req_builder = req_builder.query(&[("processDefinitionNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_names_ignore_case {
        req_builder = req_builder.query(&[("variableNamesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_values_ignore_case {
        req_builder = req_builder.query(&[("variableValuesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_variables {
        req_builder = req_builder.query(&[("processVariables", &param_value.to_string())]);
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

/// Queries for distinct topic names of external tasks that fulfill given parameters. Query can be restricted to only tasks with retries left, tasks that are locked, or tasks that are unlocked. The parameters withLockedTasks and withUnlockedTasks are exclusive. Setting them both to true will return an empty list. Providing no parameters will return a list of all distinct topic names with external tasks.
pub async fn get_topic_names(configuration: &configuration::Configuration, params: GetTopicNamesParams) -> Result<Vec<String>, Error<GetTopicNamesError>> {

    let uri_str = format!("{}/external-task/topic-names", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.with_locked_tasks {
        req_builder = req_builder.query(&[("withLockedTasks", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_unlocked_tasks {
        req_builder = req_builder.query(&[("withUnlockedTasks", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_retries_left {
        req_builder = req_builder.query(&[("withRetriesLeft", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;String&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;String&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Reports a business error in the context of a running external task by id. The error code must be specified to identify the BPMN error handler.
pub async fn handle_external_task_bpmn_error(configuration: &configuration::Configuration, params: HandleExternalTaskBpmnErrorParams) -> Result<(), Error<HandleExternalTaskBpmnErrorError>> {

    let uri_str = format!("{}/external-task/{id}/bpmnError", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.external_task_bpmn_error);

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

/// Reports a failure to execute an external task by id. A number of retries and a timeout until the task can be retried can be specified. If retries are set to 0, an incident for this task is created.
pub async fn handle_failure(configuration: &configuration::Configuration, params: HandleFailureParams) -> Result<(), Error<HandleFailureError>> {

    let uri_str = format!("{}/external-task/{id}/failure", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.external_task_failure_dto);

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

/// Lock an external task by a given id for a specified worker and amount of time.
pub async fn lock(configuration: &configuration::Configuration, params: LockParams) -> Result<(), Error<LockError>> {

    let uri_str = format!("{}/external-task/{id}/lock", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.lock_external_task_dto);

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

/// Queries for external tasks that fulfill given parameters in the form of a JSON object.  This method is slightly more powerful than the [Get External Tasks](#tag/External-Task/operation/getExternalTasks) method because it allows to specify a hierarchical result sorting.
pub async fn query_external_tasks(configuration: &configuration::Configuration, params: QueryExternalTasksParams) -> Result<Vec<models::ExternalTaskDto>, Error<QueryExternalTasksError>> {

    let uri_str = format!("{}/external-task", configuration.base_path);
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
    req_builder = req_builder.json(&params.external_task_query_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::ExternalTaskDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::ExternalTaskDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of external tasks that fulfill given parameters. This method takes the same message body as the [Get External Tasks (POST)](#tag/External-Task/operation/queryExternalTasks) method.
pub async fn query_external_tasks_count(configuration: &configuration::Configuration, params: QueryExternalTasksCountParams) -> Result<models::CountResultDto, Error<QueryExternalTasksCountError>> {

    let uri_str = format!("{}/external-task/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.external_task_query_dto);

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

/// Sets the priority of an existing external task by id. The default value of a priority is 0.
pub async fn set_external_task_resource_priority(configuration: &configuration::Configuration, params: SetExternalTaskResourcePriorityParams) -> Result<(), Error<SetExternalTaskResourcePriorityError>> {

    let uri_str = format!("{}/external-task/{id}/priority", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.priority_dto);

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

/// Sets the number of retries left to execute an external task by id. If retries are set to 0, an  incident is created.
pub async fn set_external_task_resource_retries(configuration: &configuration::Configuration, params: SetExternalTaskResourceRetriesParams) -> Result<(), Error<SetExternalTaskResourceRetriesError>> {

    let uri_str = format!("{}/external-task/{id}/retries", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.retries_dto);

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

/// Sets the number of retries left to execute external tasks by id synchronously. If retries are set to 0,  an incident is created.
pub async fn set_external_task_retries(configuration: &configuration::Configuration, params: SetExternalTaskRetriesParams) -> Result<(), Error<SetExternalTaskRetriesError>> {

    let uri_str = format!("{}/external-task/retries", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.set_retries_for_external_tasks_dto);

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

/// Sets the number of retries left to execute external tasks by id asynchronously. If retries are set to 0, an incident is created.
pub async fn set_external_task_retries_async_operation(configuration: &configuration::Configuration, params: SetExternalTaskRetriesAsyncOperationParams) -> Result<models::BatchDto, Error<SetExternalTaskRetriesAsyncOperationError>> {

    let uri_str = format!("{}/external-task/retries-async", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.set_retries_for_external_tasks_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::BatchDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::BatchDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Unlocks an external task by id. Clears the task's lock expiration time and worker id.
pub async fn unlock(configuration: &configuration::Configuration, params: UnlockParams) -> Result<(), Error<UnlockError>> {

    let uri_str = format!("{}/external-task/{id}/unlock", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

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


impl crate::error::ErrorEntity for CompleteExternalTaskResourceError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for ExtendLockError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for FetchAndLockError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetExternalTaskError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetExternalTaskErrorDetailsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetExternalTasksError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetExternalTasksCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetTopicNamesError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for HandleExternalTaskBpmnErrorError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for HandleFailureError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for LockError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryExternalTasksError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryExternalTasksCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SetExternalTaskResourcePriorityError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SetExternalTaskResourceRetriesError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SetExternalTaskRetriesError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SetExternalTaskRetriesAsyncOperationError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for UnlockError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}
