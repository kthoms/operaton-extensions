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


/// struct for typed errors of method [`get_historic_details`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricDetailsError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_details_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricDetailsCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`historic_detail`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum HistoricDetailError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`historic_detail_binary`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum HistoricDetailBinaryError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_historic_details`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryHistoricDetailsError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Queries for historic details that fulfill the given parameters. The size of the result set can be retrieved by using the [Get Historic Detail Count](#tag/Historic-Detail/operation/getHistoricDetailsCount) method.
pub async fn get_historic_details(configuration: &configuration::Configuration, process_instance_id: Option<&str>, process_instance_id_in: Option<&str>, execution_id: Option<&str>, task_id: Option<&str>, activity_instance_id: Option<&str>, case_instance_id: Option<&str>, case_execution_id: Option<&str>, variable_instance_id: Option<&str>, variable_type_in: Option<&str>, variable_name_like: Option<&str>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, user_operation_id: Option<&str>, form_fields: Option<bool>, variable_updates: Option<bool>, exclude_task_details: Option<bool>, initial: Option<bool>, occurred_before: Option<chrono::DateTime<chrono::FixedOffset>>, occurred_after: Option<chrono::DateTime<chrono::FixedOffset>>, sort_by: Option<&str>, sort_order: Option<&str>, first_result: Option<i32>, max_results: Option<i32>, deserialize_values: Option<bool>) -> Result<Vec<models::HistoricDetailDto>, Error<GetHistoricDetailsError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_process_instance_id = process_instance_id;
    let p_query_process_instance_id_in = process_instance_id_in;
    let p_query_execution_id = execution_id;
    let p_query_task_id = task_id;
    let p_query_activity_instance_id = activity_instance_id;
    let p_query_case_instance_id = case_instance_id;
    let p_query_case_execution_id = case_execution_id;
    let p_query_variable_instance_id = variable_instance_id;
    let p_query_variable_type_in = variable_type_in;
    let p_query_variable_name_like = variable_name_like;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_user_operation_id = user_operation_id;
    let p_query_form_fields = form_fields;
    let p_query_variable_updates = variable_updates;
    let p_query_exclude_task_details = exclude_task_details;
    let p_query_initial = initial;
    let p_query_occurred_before = occurred_before;
    let p_query_occurred_after = occurred_after;
    let p_query_sort_by = sort_by;
    let p_query_sort_order = sort_order;
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;
    let p_query_deserialize_values = deserialize_values;

    let uri_str = format!("{}/history/detail", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id_in {
        req_builder = req_builder.query(&[("processInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_id {
        req_builder = req_builder.query(&[("taskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_activity_instance_id {
        req_builder = req_builder.query(&[("activityInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_execution_id {
        req_builder = req_builder.query(&[("caseExecutionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_instance_id {
        req_builder = req_builder.query(&[("variableInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_type_in {
        req_builder = req_builder.query(&[("variableTypeIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_name_like {
        req_builder = req_builder.query(&[("variableNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_user_operation_id {
        req_builder = req_builder.query(&[("userOperationId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_form_fields {
        req_builder = req_builder.query(&[("formFields", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_updates {
        req_builder = req_builder.query(&[("variableUpdates", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_exclude_task_details {
        req_builder = req_builder.query(&[("excludeTaskDetails", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_initial {
        req_builder = req_builder.query(&[("initial", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_occurred_before {
        req_builder = req_builder.query(&[("occurredBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_occurred_after {
        req_builder = req_builder.query(&[("occurredAfter", &crate::dates::format_date(param_value)?)]);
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
    if let Some(ref param_value) = p_query_deserialize_values {
        req_builder = req_builder.query(&[("deserializeValues", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricDetailDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricDetailDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetHistoricDetailsError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for the number of historic details that fulfill the given parameters. Takes the same parameters as the [Get Historic Details](#tag/Historic-Detail/operation/getHistoricDetails) method.
pub async fn get_historic_details_count(configuration: &configuration::Configuration, process_instance_id: Option<&str>, process_instance_id_in: Option<&str>, execution_id: Option<&str>, task_id: Option<&str>, activity_instance_id: Option<&str>, case_instance_id: Option<&str>, case_execution_id: Option<&str>, variable_instance_id: Option<&str>, variable_type_in: Option<&str>, variable_name_like: Option<&str>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, user_operation_id: Option<&str>, form_fields: Option<bool>, variable_updates: Option<bool>, exclude_task_details: Option<bool>, initial: Option<bool>, occurred_before: Option<chrono::DateTime<chrono::FixedOffset>>, occurred_after: Option<chrono::DateTime<chrono::FixedOffset>>) -> Result<models::CountResultDto, Error<GetHistoricDetailsCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_process_instance_id = process_instance_id;
    let p_query_process_instance_id_in = process_instance_id_in;
    let p_query_execution_id = execution_id;
    let p_query_task_id = task_id;
    let p_query_activity_instance_id = activity_instance_id;
    let p_query_case_instance_id = case_instance_id;
    let p_query_case_execution_id = case_execution_id;
    let p_query_variable_instance_id = variable_instance_id;
    let p_query_variable_type_in = variable_type_in;
    let p_query_variable_name_like = variable_name_like;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_user_operation_id = user_operation_id;
    let p_query_form_fields = form_fields;
    let p_query_variable_updates = variable_updates;
    let p_query_exclude_task_details = exclude_task_details;
    let p_query_initial = initial;
    let p_query_occurred_before = occurred_before;
    let p_query_occurred_after = occurred_after;

    let uri_str = format!("{}/history/detail/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id_in {
        req_builder = req_builder.query(&[("processInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_id {
        req_builder = req_builder.query(&[("taskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_activity_instance_id {
        req_builder = req_builder.query(&[("activityInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_execution_id {
        req_builder = req_builder.query(&[("caseExecutionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_instance_id {
        req_builder = req_builder.query(&[("variableInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_type_in {
        req_builder = req_builder.query(&[("variableTypeIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_name_like {
        req_builder = req_builder.query(&[("variableNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_user_operation_id {
        req_builder = req_builder.query(&[("userOperationId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_form_fields {
        req_builder = req_builder.query(&[("formFields", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_updates {
        req_builder = req_builder.query(&[("variableUpdates", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_exclude_task_details {
        req_builder = req_builder.query(&[("excludeTaskDetails", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_initial {
        req_builder = req_builder.query(&[("initial", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_occurred_before {
        req_builder = req_builder.query(&[("occurredBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_occurred_after {
        req_builder = req_builder.query(&[("occurredAfter", &crate::dates::format_date(param_value)?)]);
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
        let entity: Option<GetHistoricDetailsCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves a historic detail by id.
pub async fn historic_detail(configuration: &configuration::Configuration, id: &str, deserialize_value: Option<bool>) -> Result<models::HistoricDetailDto, Error<HistoricDetailError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_query_deserialize_value = deserialize_value;

    let uri_str = format!("{}/history/detail/{id}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_deserialize_value {
        req_builder = req_builder.query(&[("deserializeValue", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::HistoricDetailDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::HistoricDetailDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<HistoricDetailError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the content of a historic variable update by id. Applicable for byte array and file variables.
pub async fn historic_detail_binary(configuration: &configuration::Configuration, id: &str) -> Result<reqwest::Response, Error<HistoricDetailBinaryError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/history/detail/{id}/data", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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

    if !status.is_client_error() && !status.is_server_error() {
        Ok(resp)
    } else {
        let content = resp.text().await?;
        let entity: Option<HistoricDetailBinaryError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for historic details that fulfill the given parameters. This method is slightly more powerful than the [Get Historic Details](#tag/Historic-Detail/operation/getHistoricDetails) method because it allows sorting by multiple parameters. The size of the result set can be retrieved by using the [Get Historic Detail Count](#tag/Historic-Detail/operation/getHistoricDetailsCount) method.
pub async fn query_historic_details(configuration: &configuration::Configuration, first_result: Option<i32>, max_results: Option<i32>, deserialize_values: Option<bool>, historic_detail_query_dto: Option<models::HistoricDetailQueryDto>) -> Result<Vec<models::HistoricDetailDto>, Error<QueryHistoricDetailsError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;
    let p_query_deserialize_values = deserialize_values;
    let p_body_historic_detail_query_dto = historic_detail_query_dto;

    let uri_str = format!("{}/history/detail", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref param_value) = p_query_first_result {
        req_builder = req_builder.query(&[("firstResult", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_max_results {
        req_builder = req_builder.query(&[("maxResults", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_deserialize_values {
        req_builder = req_builder.query(&[("deserializeValues", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_historic_detail_query_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricDetailDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricDetailDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<QueryHistoricDetailsError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

