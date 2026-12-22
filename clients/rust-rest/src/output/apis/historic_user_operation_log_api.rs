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
pub async fn clear_annotation_user_operation_log(configuration: &configuration::Configuration, operation_id: &str) -> Result<(), Error<ClearAnnotationUserOperationLogError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_operation_id = operation_id;

    let uri_str = format!("{}/history/user-operation/{operationId}/clear-annotation", configuration.base_path.trim_end_matches('/'), operationId=crate::apis::path_segment(p_path_operation_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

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
        let entity: Option<ClearAnnotationUserOperationLogError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for the number of user operation log entries that fulfill the given parameters. Takes the same parameters as the [Get User Operation Log (Historic)](#tag/Historic-User-Operation-Log/operation/queryUserOperationEntries) method.
pub async fn query_user_operation_count(configuration: &configuration::Configuration, deployment_id: Option<&str>, process_definition_id: Option<&str>, process_definition_key: Option<&str>, process_instance_id: Option<&str>, execution_id: Option<&str>, case_definition_id: Option<&str>, case_instance_id: Option<&str>, case_execution_id: Option<&str>, task_id: Option<&str>, external_task_id: Option<&str>, batch_id: Option<&str>, job_id: Option<&str>, job_definition_id: Option<&str>, user_id: Option<&str>, operation_id: Option<&str>, operation_type: Option<&str>, entity_type: Option<&str>, entity_type_in: Option<&str>, category: Option<&str>, category_in: Option<&str>, property: Option<&str>, after_timestamp: Option<chrono::DateTime<chrono::FixedOffset>>, before_timestamp: Option<chrono::DateTime<chrono::FixedOffset>>) -> Result<models::CountResultDto, Error<QueryUserOperationCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_deployment_id = deployment_id;
    let p_query_process_definition_id = process_definition_id;
    let p_query_process_definition_key = process_definition_key;
    let p_query_process_instance_id = process_instance_id;
    let p_query_execution_id = execution_id;
    let p_query_case_definition_id = case_definition_id;
    let p_query_case_instance_id = case_instance_id;
    let p_query_case_execution_id = case_execution_id;
    let p_query_task_id = task_id;
    let p_query_external_task_id = external_task_id;
    let p_query_batch_id = batch_id;
    let p_query_job_id = job_id;
    let p_query_job_definition_id = job_definition_id;
    let p_query_user_id = user_id;
    let p_query_operation_id = operation_id;
    let p_query_operation_type = operation_type;
    let p_query_entity_type = entity_type;
    let p_query_entity_type_in = entity_type_in;
    let p_query_category = category;
    let p_query_category_in = category_in;
    let p_query_property = property;
    let p_query_after_timestamp = after_timestamp;
    let p_query_before_timestamp = before_timestamp;

    let uri_str = format!("{}/history/user-operation/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_deployment_id {
        req_builder = req_builder.query(&[("deploymentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_definition_id {
        req_builder = req_builder.query(&[("caseDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_execution_id {
        req_builder = req_builder.query(&[("caseExecutionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_id {
        req_builder = req_builder.query(&[("taskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_external_task_id {
        req_builder = req_builder.query(&[("externalTaskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_batch_id {
        req_builder = req_builder.query(&[("batchId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_job_id {
        req_builder = req_builder.query(&[("jobId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_job_definition_id {
        req_builder = req_builder.query(&[("jobDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_user_id {
        req_builder = req_builder.query(&[("userId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_operation_id {
        req_builder = req_builder.query(&[("operationId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_operation_type {
        req_builder = req_builder.query(&[("operationType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_entity_type {
        req_builder = req_builder.query(&[("entityType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_entity_type_in {
        req_builder = req_builder.query(&[("entityTypeIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_category {
        req_builder = req_builder.query(&[("category", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_category_in {
        req_builder = req_builder.query(&[("categoryIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_property {
        req_builder = req_builder.query(&[("property", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_after_timestamp {
        req_builder = req_builder.query(&[("afterTimestamp", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_before_timestamp {
        req_builder = req_builder.query(&[("beforeTimestamp", &crate::dates::format_date(param_value)?)]);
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
        let entity: Option<QueryUserOperationCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for user operation log entries that fulfill the given parameters. The size of the result set can be retrieved by using the [Get User Operation Log Count](#tag/Historic-User-Operation-Log/operation/queryUserOperationCount) method.  Note that the properties of operation log entries are interpreted as restrictions on the entities they apply to. That means, if a single process instance is updated, the field `processInstanceId` is populated. If a single operation updates all process instances of the same process definition, the field `processInstanceId` is `null` (a `null` restriction is viewed as a wildcard, i.e., matches a process instance with any id) and the field `processDefinitionId` is populated. This way, which entities were changed by a user operation can easily be reconstructed.
pub async fn query_user_operation_entries(configuration: &configuration::Configuration, deployment_id: Option<&str>, process_definition_id: Option<&str>, process_definition_key: Option<&str>, process_instance_id: Option<&str>, execution_id: Option<&str>, case_definition_id: Option<&str>, case_instance_id: Option<&str>, case_execution_id: Option<&str>, task_id: Option<&str>, external_task_id: Option<&str>, batch_id: Option<&str>, job_id: Option<&str>, job_definition_id: Option<&str>, user_id: Option<&str>, operation_id: Option<&str>, operation_type: Option<&str>, entity_type: Option<&str>, entity_type_in: Option<&str>, category: Option<&str>, category_in: Option<&str>, property: Option<&str>, after_timestamp: Option<chrono::DateTime<chrono::FixedOffset>>, before_timestamp: Option<chrono::DateTime<chrono::FixedOffset>>, sort_by: Option<&str>, sort_order: Option<&str>, first_result: Option<i32>, max_results: Option<i32>) -> Result<Vec<models::UserOperationLogEntryDto>, Error<QueryUserOperationEntriesError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_deployment_id = deployment_id;
    let p_query_process_definition_id = process_definition_id;
    let p_query_process_definition_key = process_definition_key;
    let p_query_process_instance_id = process_instance_id;
    let p_query_execution_id = execution_id;
    let p_query_case_definition_id = case_definition_id;
    let p_query_case_instance_id = case_instance_id;
    let p_query_case_execution_id = case_execution_id;
    let p_query_task_id = task_id;
    let p_query_external_task_id = external_task_id;
    let p_query_batch_id = batch_id;
    let p_query_job_id = job_id;
    let p_query_job_definition_id = job_definition_id;
    let p_query_user_id = user_id;
    let p_query_operation_id = operation_id;
    let p_query_operation_type = operation_type;
    let p_query_entity_type = entity_type;
    let p_query_entity_type_in = entity_type_in;
    let p_query_category = category;
    let p_query_category_in = category_in;
    let p_query_property = property;
    let p_query_after_timestamp = after_timestamp;
    let p_query_before_timestamp = before_timestamp;
    let p_query_sort_by = sort_by;
    let p_query_sort_order = sort_order;
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;

    let uri_str = format!("{}/history/user-operation", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_deployment_id {
        req_builder = req_builder.query(&[("deploymentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_definition_id {
        req_builder = req_builder.query(&[("caseDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_execution_id {
        req_builder = req_builder.query(&[("caseExecutionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_id {
        req_builder = req_builder.query(&[("taskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_external_task_id {
        req_builder = req_builder.query(&[("externalTaskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_batch_id {
        req_builder = req_builder.query(&[("batchId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_job_id {
        req_builder = req_builder.query(&[("jobId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_job_definition_id {
        req_builder = req_builder.query(&[("jobDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_user_id {
        req_builder = req_builder.query(&[("userId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_operation_id {
        req_builder = req_builder.query(&[("operationId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_operation_type {
        req_builder = req_builder.query(&[("operationType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_entity_type {
        req_builder = req_builder.query(&[("entityType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_entity_type_in {
        req_builder = req_builder.query(&[("entityTypeIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_category {
        req_builder = req_builder.query(&[("category", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_category_in {
        req_builder = req_builder.query(&[("categoryIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_property {
        req_builder = req_builder.query(&[("property", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_after_timestamp {
        req_builder = req_builder.query(&[("afterTimestamp", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_before_timestamp {
        req_builder = req_builder.query(&[("beforeTimestamp", &crate::dates::format_date(param_value)?)]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::UserOperationLogEntryDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::UserOperationLogEntryDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<QueryUserOperationEntriesError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Set an annotation for auditing reasons.
pub async fn set_annotation_user_operation_log(configuration: &configuration::Configuration, operation_id: &str, annotation_dto: Option<models::AnnotationDto>) -> Result<(), Error<SetAnnotationUserOperationLogError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_operation_id = operation_id;
    let p_body_annotation_dto = annotation_dto;

    let uri_str = format!("{}/history/user-operation/{operationId}/set-annotation", configuration.base_path.trim_end_matches('/'), operationId=crate::apis::path_segment(p_path_operation_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_annotation_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<SetAnnotationUserOperationLogError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

