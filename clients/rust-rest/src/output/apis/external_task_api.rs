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
pub async fn complete_external_task_resource(configuration: &configuration::Configuration, id: &str, complete_external_task_dto: Option<models::CompleteExternalTaskDto>) -> Result<(), Error<CompleteExternalTaskResourceError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_complete_external_task_dto = complete_external_task_dto;

    let uri_str = format!("{}/external-task/{id}/complete", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_complete_external_task_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<CompleteExternalTaskResourceError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Extends the timeout of the lock by a given amount of time.
pub async fn extend_lock(configuration: &configuration::Configuration, id: &str, extend_lock_on_external_task_dto: Option<models::ExtendLockOnExternalTaskDto>) -> Result<(), Error<ExtendLockError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_extend_lock_on_external_task_dto = extend_lock_on_external_task_dto;

    let uri_str = format!("{}/external-task/{id}/extendLock", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_extend_lock_on_external_task_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<ExtendLockError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Fetches and locks a specific number of external tasks for execution by a worker. Query can be restricted to specific task topics and for each task topic an individual lock time can be provided.
pub async fn fetch_and_lock(configuration: &configuration::Configuration, fetch_external_tasks_dto: Option<models::FetchExternalTasksDto>) -> Result<Vec<models::LockedExternalTaskDto>, Error<FetchAndLockError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_body_fetch_external_tasks_dto = fetch_external_tasks_dto;

    let uri_str = format!("{}/external-task/fetchAndLock", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_fetch_external_tasks_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::LockedExternalTaskDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::LockedExternalTaskDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<FetchAndLockError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves an external task by id, corresponding to the `ExternalTask` interface in the engine.
pub async fn get_external_task(configuration: &configuration::Configuration, id: &str) -> Result<models::ExternalTaskDto, Error<GetExternalTaskError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/external-task/{id}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ExternalTaskDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ExternalTaskDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetExternalTaskError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the error details in the context of a running external task by id.
pub async fn get_external_task_error_details(configuration: &configuration::Configuration, id: &str) -> Result<Option<String>, Error<GetExternalTaskErrorDetailsError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/external-task/{id}/errorDetails", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
        let content = resp.text().await?;
        if status == reqwest::StatusCode::NO_CONTENT {
            return Ok(None);
        }
        match content_type {
            ContentType::Json => serde_json::from_str(&content).map_err(|e| Error::unreadable(status, &url, &content, e)).map(Some),
            ContentType::Text => return Ok(Some(content)),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `String`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetExternalTaskErrorDetailsError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for the external tasks that fulfill given parameters. Parameters may be static as well as dynamic runtime properties of executions. The size of the result set can be retrieved by using the [Get External Task Count](#tag/External-Task/operation/getExternalTasksCount) method.
pub async fn get_external_tasks(configuration: &configuration::Configuration, external_task_id: Option<&str>, external_task_id_in: Option<&str>, topic_name: Option<&str>, worker_id: Option<&str>, locked: Option<bool>, not_locked: Option<bool>, with_retries_left: Option<bool>, no_retries_left: Option<bool>, lock_expiration_after: Option<chrono::DateTime<chrono::FixedOffset>>, lock_expiration_before: Option<chrono::DateTime<chrono::FixedOffset>>, activity_id: Option<&str>, activity_id_in: Option<&str>, execution_id: Option<&str>, process_instance_id: Option<&str>, process_instance_id_in: Option<&str>, process_definition_id: Option<&str>, tenant_id_in: Option<&str>, active: Option<bool>, suspended: Option<bool>, priority_higher_than_or_equals: Option<i64>, priority_lower_than_or_equals: Option<i64>, process_definition_key: Option<&str>, process_definition_key_in: Option<&str>, process_definition_name: Option<&str>, process_definition_name_like: Option<&str>, variable_names_ignore_case: Option<bool>, variable_values_ignore_case: Option<bool>, process_variables: Option<&str>, sort_by: Option<&str>, sort_order: Option<&str>, first_result: Option<i32>, max_results: Option<i32>) -> Result<Vec<models::ExternalTaskDto>, Error<GetExternalTasksError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_external_task_id = external_task_id;
    let p_query_external_task_id_in = external_task_id_in;
    let p_query_topic_name = topic_name;
    let p_query_worker_id = worker_id;
    let p_query_locked = locked;
    let p_query_not_locked = not_locked;
    let p_query_with_retries_left = with_retries_left;
    let p_query_no_retries_left = no_retries_left;
    let p_query_lock_expiration_after = lock_expiration_after;
    let p_query_lock_expiration_before = lock_expiration_before;
    let p_query_activity_id = activity_id;
    let p_query_activity_id_in = activity_id_in;
    let p_query_execution_id = execution_id;
    let p_query_process_instance_id = process_instance_id;
    let p_query_process_instance_id_in = process_instance_id_in;
    let p_query_process_definition_id = process_definition_id;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_active = active;
    let p_query_suspended = suspended;
    let p_query_priority_higher_than_or_equals = priority_higher_than_or_equals;
    let p_query_priority_lower_than_or_equals = priority_lower_than_or_equals;
    let p_query_process_definition_key = process_definition_key;
    let p_query_process_definition_key_in = process_definition_key_in;
    let p_query_process_definition_name = process_definition_name;
    let p_query_process_definition_name_like = process_definition_name_like;
    let p_query_variable_names_ignore_case = variable_names_ignore_case;
    let p_query_variable_values_ignore_case = variable_values_ignore_case;
    let p_query_process_variables = process_variables;
    let p_query_sort_by = sort_by;
    let p_query_sort_order = sort_order;
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;

    let uri_str = format!("{}/external-task", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_external_task_id {
        req_builder = req_builder.query(&[("externalTaskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_external_task_id_in {
        req_builder = req_builder.query(&[("externalTaskIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_topic_name {
        req_builder = req_builder.query(&[("topicName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_worker_id {
        req_builder = req_builder.query(&[("workerId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_locked {
        req_builder = req_builder.query(&[("locked", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_not_locked {
        req_builder = req_builder.query(&[("notLocked", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_retries_left {
        req_builder = req_builder.query(&[("withRetriesLeft", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_no_retries_left {
        req_builder = req_builder.query(&[("noRetriesLeft", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_lock_expiration_after {
        req_builder = req_builder.query(&[("lockExpirationAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_lock_expiration_before {
        req_builder = req_builder.query(&[("lockExpirationBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_activity_id {
        req_builder = req_builder.query(&[("activityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_activity_id_in {
        req_builder = req_builder.query(&[("activityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id_in {
        req_builder = req_builder.query(&[("processInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_active {
        req_builder = req_builder.query(&[("active", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_suspended {
        req_builder = req_builder.query(&[("suspended", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_priority_higher_than_or_equals {
        req_builder = req_builder.query(&[("priorityHigherThanOrEquals", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_priority_lower_than_or_equals {
        req_builder = req_builder.query(&[("priorityLowerThanOrEquals", &param_value.to_string())]);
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
    if let Some(ref param_value) = p_query_variable_names_ignore_case {
        req_builder = req_builder.query(&[("variableNamesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_values_ignore_case {
        req_builder = req_builder.query(&[("variableValuesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_variables {
        req_builder = req_builder.query(&[("processVariables", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::ExternalTaskDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::ExternalTaskDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetExternalTasksError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for the number of external tasks that fulfill given parameters. Takes the same parameters as the [Get External Tasks](#tag/External-Task/operation/getExternalTasks) method.
pub async fn get_external_tasks_count(configuration: &configuration::Configuration, external_task_id: Option<&str>, external_task_id_in: Option<&str>, topic_name: Option<&str>, worker_id: Option<&str>, locked: Option<bool>, not_locked: Option<bool>, with_retries_left: Option<bool>, no_retries_left: Option<bool>, lock_expiration_after: Option<chrono::DateTime<chrono::FixedOffset>>, lock_expiration_before: Option<chrono::DateTime<chrono::FixedOffset>>, activity_id: Option<&str>, activity_id_in: Option<&str>, execution_id: Option<&str>, process_instance_id: Option<&str>, process_instance_id_in: Option<&str>, process_definition_id: Option<&str>, tenant_id_in: Option<&str>, active: Option<bool>, suspended: Option<bool>, priority_higher_than_or_equals: Option<i64>, priority_lower_than_or_equals: Option<i64>, process_definition_key: Option<&str>, process_definition_key_in: Option<&str>, process_definition_name: Option<&str>, process_definition_name_like: Option<&str>, variable_names_ignore_case: Option<bool>, variable_values_ignore_case: Option<bool>, process_variables: Option<&str>) -> Result<models::CountResultDto, Error<GetExternalTasksCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_external_task_id = external_task_id;
    let p_query_external_task_id_in = external_task_id_in;
    let p_query_topic_name = topic_name;
    let p_query_worker_id = worker_id;
    let p_query_locked = locked;
    let p_query_not_locked = not_locked;
    let p_query_with_retries_left = with_retries_left;
    let p_query_no_retries_left = no_retries_left;
    let p_query_lock_expiration_after = lock_expiration_after;
    let p_query_lock_expiration_before = lock_expiration_before;
    let p_query_activity_id = activity_id;
    let p_query_activity_id_in = activity_id_in;
    let p_query_execution_id = execution_id;
    let p_query_process_instance_id = process_instance_id;
    let p_query_process_instance_id_in = process_instance_id_in;
    let p_query_process_definition_id = process_definition_id;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_active = active;
    let p_query_suspended = suspended;
    let p_query_priority_higher_than_or_equals = priority_higher_than_or_equals;
    let p_query_priority_lower_than_or_equals = priority_lower_than_or_equals;
    let p_query_process_definition_key = process_definition_key;
    let p_query_process_definition_key_in = process_definition_key_in;
    let p_query_process_definition_name = process_definition_name;
    let p_query_process_definition_name_like = process_definition_name_like;
    let p_query_variable_names_ignore_case = variable_names_ignore_case;
    let p_query_variable_values_ignore_case = variable_values_ignore_case;
    let p_query_process_variables = process_variables;

    let uri_str = format!("{}/external-task/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_external_task_id {
        req_builder = req_builder.query(&[("externalTaskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_external_task_id_in {
        req_builder = req_builder.query(&[("externalTaskIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_topic_name {
        req_builder = req_builder.query(&[("topicName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_worker_id {
        req_builder = req_builder.query(&[("workerId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_locked {
        req_builder = req_builder.query(&[("locked", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_not_locked {
        req_builder = req_builder.query(&[("notLocked", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_retries_left {
        req_builder = req_builder.query(&[("withRetriesLeft", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_no_retries_left {
        req_builder = req_builder.query(&[("noRetriesLeft", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_lock_expiration_after {
        req_builder = req_builder.query(&[("lockExpirationAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_lock_expiration_before {
        req_builder = req_builder.query(&[("lockExpirationBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_activity_id {
        req_builder = req_builder.query(&[("activityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_activity_id_in {
        req_builder = req_builder.query(&[("activityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id_in {
        req_builder = req_builder.query(&[("processInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_active {
        req_builder = req_builder.query(&[("active", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_suspended {
        req_builder = req_builder.query(&[("suspended", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_priority_higher_than_or_equals {
        req_builder = req_builder.query(&[("priorityHigherThanOrEquals", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_priority_lower_than_or_equals {
        req_builder = req_builder.query(&[("priorityLowerThanOrEquals", &param_value.to_string())]);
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
    if let Some(ref param_value) = p_query_variable_names_ignore_case {
        req_builder = req_builder.query(&[("variableNamesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_values_ignore_case {
        req_builder = req_builder.query(&[("variableValuesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_variables {
        req_builder = req_builder.query(&[("processVariables", &param_value.to_string())]);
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
        let entity: Option<GetExternalTasksCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for distinct topic names of external tasks that fulfill given parameters. Query can be restricted to only tasks with retries left, tasks that are locked, or tasks that are unlocked. The parameters withLockedTasks and withUnlockedTasks are exclusive. Setting them both to true will return an empty list. Providing no parameters will return a list of all distinct topic names with external tasks.
pub async fn get_topic_names(configuration: &configuration::Configuration, with_locked_tasks: Option<bool>, with_unlocked_tasks: Option<bool>, with_retries_left: Option<bool>) -> Result<Vec<String>, Error<GetTopicNamesError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_with_locked_tasks = with_locked_tasks;
    let p_query_with_unlocked_tasks = with_unlocked_tasks;
    let p_query_with_retries_left = with_retries_left;

    let uri_str = format!("{}/external-task/topic-names", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_with_locked_tasks {
        req_builder = req_builder.query(&[("withLockedTasks", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_unlocked_tasks {
        req_builder = req_builder.query(&[("withUnlockedTasks", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_retries_left {
        req_builder = req_builder.query(&[("withRetriesLeft", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;String&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;String&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetTopicNamesError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Reports a business error in the context of a running external task by id. The error code must be specified to identify the BPMN error handler.
pub async fn handle_external_task_bpmn_error(configuration: &configuration::Configuration, id: &str, external_task_bpmn_error: Option<models::ExternalTaskBpmnError>) -> Result<(), Error<HandleExternalTaskBpmnErrorError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_external_task_bpmn_error = external_task_bpmn_error;

    let uri_str = format!("{}/external-task/{id}/bpmnError", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_external_task_bpmn_error);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<HandleExternalTaskBpmnErrorError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Reports a failure to execute an external task by id. A number of retries and a timeout until the task can be retried can be specified. If retries are set to 0, an incident for this task is created.
pub async fn handle_failure(configuration: &configuration::Configuration, id: &str, external_task_failure_dto: Option<models::ExternalTaskFailureDto>) -> Result<(), Error<HandleFailureError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_external_task_failure_dto = external_task_failure_dto;

    let uri_str = format!("{}/external-task/{id}/failure", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_external_task_failure_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<HandleFailureError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Lock an external task by a given id for a specified worker and amount of time.
pub async fn lock(configuration: &configuration::Configuration, id: &str, lock_external_task_dto: Option<models::LockExternalTaskDto>) -> Result<(), Error<LockError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_lock_external_task_dto = lock_external_task_dto;

    let uri_str = format!("{}/external-task/{id}/lock", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_lock_external_task_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<LockError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for external tasks that fulfill given parameters in the form of a JSON object.  This method is slightly more powerful than the [Get External Tasks](#tag/External-Task/operation/getExternalTasks) method because it allows to specify a hierarchical result sorting.
pub async fn query_external_tasks(configuration: &configuration::Configuration, first_result: Option<i32>, max_results: Option<i32>, external_task_query_dto: Option<models::ExternalTaskQueryDto>) -> Result<Vec<models::ExternalTaskDto>, Error<QueryExternalTasksError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;
    let p_body_external_task_query_dto = external_task_query_dto;

    let uri_str = format!("{}/external-task", configuration.base_path.trim_end_matches('/'));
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
    req_builder = req_builder.json(&p_body_external_task_query_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::ExternalTaskDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::ExternalTaskDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<QueryExternalTasksError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for the number of external tasks that fulfill given parameters. This method takes the same message body as the [Get External Tasks (POST)](#tag/External-Task/operation/queryExternalTasks) method.
pub async fn query_external_tasks_count(configuration: &configuration::Configuration, external_task_query_dto: Option<models::ExternalTaskQueryDto>) -> Result<models::CountResultDto, Error<QueryExternalTasksCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_body_external_task_query_dto = external_task_query_dto;

    let uri_str = format!("{}/external-task/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_external_task_query_dto);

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
        let entity: Option<QueryExternalTasksCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Sets the priority of an existing external task by id. The default value of a priority is 0.
pub async fn set_external_task_resource_priority(configuration: &configuration::Configuration, id: &str, priority_dto: Option<models::PriorityDto>) -> Result<(), Error<SetExternalTaskResourcePriorityError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_priority_dto = priority_dto;

    let uri_str = format!("{}/external-task/{id}/priority", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_priority_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<SetExternalTaskResourcePriorityError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Sets the number of retries left to execute an external task by id. If retries are set to 0, an  incident is created.
pub async fn set_external_task_resource_retries(configuration: &configuration::Configuration, id: &str, retries_dto: Option<models::RetriesDto>) -> Result<(), Error<SetExternalTaskResourceRetriesError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_retries_dto = retries_dto;

    let uri_str = format!("{}/external-task/{id}/retries", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_retries_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<SetExternalTaskResourceRetriesError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Sets the number of retries left to execute external tasks by id synchronously. If retries are set to 0,  an incident is created.
pub async fn set_external_task_retries(configuration: &configuration::Configuration, set_retries_for_external_tasks_dto: Option<models::SetRetriesForExternalTasksDto>) -> Result<(), Error<SetExternalTaskRetriesError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_body_set_retries_for_external_tasks_dto = set_retries_for_external_tasks_dto;

    let uri_str = format!("{}/external-task/retries", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_set_retries_for_external_tasks_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<SetExternalTaskRetriesError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Sets the number of retries left to execute external tasks by id asynchronously. If retries are set to 0, an incident is created.
pub async fn set_external_task_retries_async_operation(configuration: &configuration::Configuration, set_retries_for_external_tasks_dto: Option<models::SetRetriesForExternalTasksDto>) -> Result<models::BatchDto, Error<SetExternalTaskRetriesAsyncOperationError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_body_set_retries_for_external_tasks_dto = set_retries_for_external_tasks_dto;

    let uri_str = format!("{}/external-task/retries-async", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_set_retries_for_external_tasks_dto);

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
        let entity: Option<SetExternalTaskRetriesAsyncOperationError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Unlocks an external task by id. Clears the task's lock expiration time and worker id.
pub async fn unlock(configuration: &configuration::Configuration, id: &str) -> Result<(), Error<UnlockError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/external-task/{id}/unlock", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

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
        let entity: Option<UnlockError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

