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


/// struct for typed errors of method [`get_historic_identity_links`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricIdentityLinksError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_identity_links_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricIdentityLinksCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Queries for historic identity link logs that fulfill given parameters. The size of the result set can be retrieved by using the [Get Identity-Link-Log Count](#tag/Historic-Identity-Link-Log/operation/getHistoricIdentityLinksCount) method.
pub async fn get_historic_identity_links(configuration: &configuration::Configuration, r#type: Option<&str>, user_id: Option<&str>, group_id: Option<&str>, date_before: Option<chrono::DateTime<chrono::FixedOffset>>, date_after: Option<chrono::DateTime<chrono::FixedOffset>>, task_id: Option<&str>, process_definition_id: Option<&str>, process_definition_key: Option<&str>, operation_type: Option<&str>, assigner_id: Option<&str>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, sort_by: Option<&str>, sort_order: Option<&str>, first_result: Option<i32>, max_results: Option<i32>) -> Result<Vec<models::HistoricIdentityLinkLogDto>, Error<GetHistoricIdentityLinksError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_type = r#type;
    let p_query_user_id = user_id;
    let p_query_group_id = group_id;
    let p_query_date_before = date_before;
    let p_query_date_after = date_after;
    let p_query_task_id = task_id;
    let p_query_process_definition_id = process_definition_id;
    let p_query_process_definition_key = process_definition_key;
    let p_query_operation_type = operation_type;
    let p_query_assigner_id = assigner_id;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_sort_by = sort_by;
    let p_query_sort_order = sort_order;
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;

    let uri_str = format!("{}/history/identity-link-log", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_type {
        req_builder = req_builder.query(&[("type", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_user_id {
        req_builder = req_builder.query(&[("userId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_group_id {
        req_builder = req_builder.query(&[("groupId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_date_before {
        req_builder = req_builder.query(&[("dateBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_date_after {
        req_builder = req_builder.query(&[("dateAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_task_id {
        req_builder = req_builder.query(&[("taskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_operation_type {
        req_builder = req_builder.query(&[("operationType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_assigner_id {
        req_builder = req_builder.query(&[("assignerId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricIdentityLinkLogDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricIdentityLinkLogDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetHistoricIdentityLinksError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for the number of historic identity link logs that fulfill the given parameters. Takes the same parameters as the [Get Identity-Link-Logs](#tag/Historic-Identity-Link-Log/operation/getHistoricIdentityLinks) method.
pub async fn get_historic_identity_links_count(configuration: &configuration::Configuration, r#type: Option<&str>, user_id: Option<&str>, group_id: Option<&str>, date_before: Option<chrono::DateTime<chrono::FixedOffset>>, date_after: Option<chrono::DateTime<chrono::FixedOffset>>, task_id: Option<&str>, process_definition_id: Option<&str>, process_definition_key: Option<&str>, operation_type: Option<&str>, assigner_id: Option<&str>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>) -> Result<models::CountResultDto, Error<GetHistoricIdentityLinksCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_type = r#type;
    let p_query_user_id = user_id;
    let p_query_group_id = group_id;
    let p_query_date_before = date_before;
    let p_query_date_after = date_after;
    let p_query_task_id = task_id;
    let p_query_process_definition_id = process_definition_id;
    let p_query_process_definition_key = process_definition_key;
    let p_query_operation_type = operation_type;
    let p_query_assigner_id = assigner_id;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;

    let uri_str = format!("{}/history/identity-link-log/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_type {
        req_builder = req_builder.query(&[("type", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_user_id {
        req_builder = req_builder.query(&[("userId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_group_id {
        req_builder = req_builder.query(&[("groupId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_date_before {
        req_builder = req_builder.query(&[("dateBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_date_after {
        req_builder = req_builder.query(&[("dateAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_task_id {
        req_builder = req_builder.query(&[("taskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_operation_type {
        req_builder = req_builder.query(&[("operationType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_assigner_id {
        req_builder = req_builder.query(&[("assignerId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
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
        let entity: Option<GetHistoricIdentityLinksCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

