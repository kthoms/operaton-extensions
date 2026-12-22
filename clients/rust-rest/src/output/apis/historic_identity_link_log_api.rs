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

/// struct for passing parameters to the method [`get_historic_identity_links`]
#[derive(Clone, Debug, Default)]
pub struct GetHistoricIdentityLinksParams {
    /// Restricts to identity links that have the given type (candidate/assignee/owner).
    pub r#type: Option<String>,
    /// Restricts to identity links that have the given user id.
    pub user_id: Option<String>,
    /// Restricts to identity links that have the given group id.
    pub group_id: Option<String>,
    /// Restricts to identity links that have the time before the given time.
    pub date_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restricts to identity links that have the time after the given time.
    pub date_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restricts to identity links that have the given task id.
    pub task_id: Option<String>,
    /// Restricts to identity links that have the given process definition id.
    pub process_definition_id: Option<String>,
    /// Restricts to identity links that have the given process definition key.
    pub process_definition_key: Option<String>,
    /// Restricts to identity links that have the given operationType (add/delete).
    pub operation_type: Option<String>,
    /// Restricts to identity links that have the given assigner id.
    pub assigner_id: Option<String>,
    /// Filter by a comma-separated list of tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include historic identity links that belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Sort the results lexicographically by a given criterion. Must be used in conjunction with the sortOrder parameter.
    pub sort_by: Option<String>,
    /// Sort the results in a given order. Values may be asc for ascending order or desc for descending order. Must be used in conjunction with the sortBy parameter.
    pub sort_order: Option<String>,
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>
}

/// struct for passing parameters to the method [`get_historic_identity_links_count`]
#[derive(Clone, Debug, Default)]
pub struct GetHistoricIdentityLinksCountParams {
    /// Restricts to identity links that have the given type (candidate/assignee/owner).
    pub r#type: Option<String>,
    /// Restricts to identity links that have the given user id.
    pub user_id: Option<String>,
    /// Restricts to identity links that have the given group id.
    pub group_id: Option<String>,
    /// Restricts to identity links that have the time before the given time.
    pub date_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restricts to identity links that have the time after the given time.
    pub date_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restricts to identity links that have the given task id.
    pub task_id: Option<String>,
    /// Restricts to identity links that have the given process definition id.
    pub process_definition_id: Option<String>,
    /// Restricts to identity links that have the given process definition key.
    pub process_definition_key: Option<String>,
    /// Restricts to identity links that have the given operationType (add/delete).
    pub operation_type: Option<String>,
    /// Restricts to identity links that have the given assigner id.
    pub assigner_id: Option<String>,
    /// Filter by a comma-separated list of tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include historic identity links that belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>
}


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
pub async fn get_historic_identity_links(configuration: &configuration::Configuration, params: GetHistoricIdentityLinksParams) -> Result<Vec<models::HistoricIdentityLinkLogDto>, Error<GetHistoricIdentityLinksError>> {

    let uri_str = format!("{}/history/identity-link-log", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.r#type {
        req_builder = req_builder.query(&[("type", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.user_id {
        req_builder = req_builder.query(&[("userId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.group_id {
        req_builder = req_builder.query(&[("groupId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.date_before {
        req_builder = req_builder.query(&[("dateBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.date_after {
        req_builder = req_builder.query(&[("dateAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.task_id {
        req_builder = req_builder.query(&[("taskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.operation_type {
        req_builder = req_builder.query(&[("operationType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.assigner_id {
        req_builder = req_builder.query(&[("assignerId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricIdentityLinkLogDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricIdentityLinkLogDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of historic identity link logs that fulfill the given parameters. Takes the same parameters as the [Get Identity-Link-Logs](#tag/Historic-Identity-Link-Log/operation/getHistoricIdentityLinks) method.
pub async fn get_historic_identity_links_count(configuration: &configuration::Configuration, params: GetHistoricIdentityLinksCountParams) -> Result<models::CountResultDto, Error<GetHistoricIdentityLinksCountError>> {

    let uri_str = format!("{}/history/identity-link-log/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.r#type {
        req_builder = req_builder.query(&[("type", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.user_id {
        req_builder = req_builder.query(&[("userId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.group_id {
        req_builder = req_builder.query(&[("groupId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.date_before {
        req_builder = req_builder.query(&[("dateBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.date_after {
        req_builder = req_builder.query(&[("dateAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.task_id {
        req_builder = req_builder.query(&[("taskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.operation_type {
        req_builder = req_builder.query(&[("operationType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.assigner_id {
        req_builder = req_builder.query(&[("assignerId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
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


impl crate::error::ErrorEntity for GetHistoricIdentityLinksError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetHistoricIdentityLinksCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}
