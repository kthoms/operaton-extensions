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

/// struct for passing parameters to the method [`get_cleanable_historic_decision_instance_report`]
#[derive(Clone, Debug, Default)]
pub struct GetCleanableHistoricDecisionInstanceReportParams {
    /// Filter by decision definition ids. Must be a comma-separated list of decision definition ids.
    pub decision_definition_id_in: Option<String>,
    /// Filter by decision definition keys. Must be a comma-separated list of decision definition keys.
    pub decision_definition_key_in: Option<String>,
    /// Filter by a comma-separated list of tenant ids. A decision definition must have one of the given tenant  ids.
    pub tenant_id_in: Option<String>,
    /// Only include decision definitions which belong to no tenant. Value may only be `true`, as `false`  is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Only include decision instances which have more than zero finished instances. Value may only be `true`,  as `false` is the default behavior.
    pub compact: Option<bool>,
    /// Sort the results lexicographically by a given criterion. Must be used in conjunction with the sortOrder parameter.
    pub sort_by: Option<String>,
    /// Sort the results in a given order. Values may be asc for ascending order or desc for descending order. Must be used in conjunction with the sortBy parameter.
    pub sort_order: Option<String>,
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>
}

/// struct for passing parameters to the method [`get_cleanable_historic_decision_instance_report_count`]
#[derive(Clone, Debug, Default)]
pub struct GetCleanableHistoricDecisionInstanceReportCountParams {
    /// Filter by decision definition ids. Must be a comma-separated list of decision definition ids.
    pub decision_definition_id_in: Option<String>,
    /// Filter by decision definition keys. Must be a comma-separated list of decision definition keys.
    pub decision_definition_key_in: Option<String>,
    /// Filter by a comma-separated list of tenant ids. A decision definition must have one of the given tenant  ids.
    pub tenant_id_in: Option<String>,
    /// Only include decision definitions which belong to no tenant. Value may only be `true`, as `false`  is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Only include decision instances which have more than zero finished instances. Value may only be `true`,  as `false` is the default behavior.
    pub compact: Option<bool>
}


/// struct for typed errors of method [`get_cleanable_historic_decision_instance_report`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetCleanableHistoricDecisionInstanceReportError {
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_cleanable_historic_decision_instance_report_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetCleanableHistoricDecisionInstanceReportCountError {
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Retrieves a report about a decision definition and finished decision instances relevant to history cleanup (see [History cleanup](https://docs.operaton.org/docs/documentation/user-guide/process-engine/history/history-cleanup)), so that you can tune the history time to live. These reports include the count of the finished historic decision instances, cleanable decision instances and basic decision definition data - id, key, name and version. The size of the result set can be retrieved by using the  [Get Cleanable Decision Instance Report Count](#tag/Historic-Decision-Definition/operation/getCleanableHistoricDecisionInstanceReportCount) method.
pub async fn get_cleanable_historic_decision_instance_report(configuration: &configuration::Configuration, params: GetCleanableHistoricDecisionInstanceReportParams) -> Result<Vec<models::CleanableHistoricDecisionInstanceReportResultDto>, Error<GetCleanableHistoricDecisionInstanceReportError>> {

    let uri_str = format!("{}/history/decision-definition/cleanable-decision-instance-report", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.decision_definition_id_in {
        req_builder = req_builder.query(&[("decisionDefinitionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_definition_key_in {
        req_builder = req_builder.query(&[("decisionDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.compact {
        req_builder = req_builder.query(&[("compact", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::CleanableHistoricDecisionInstanceReportResultDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::CleanableHistoricDecisionInstanceReportResultDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of report results about a decision definition and finished decision instances relevant to history cleanup (see [History cleanup](https://docs.operaton.org/docs/documentation/user-guide/process-engine/history/history-cleanup)). Takes the same parameters as the [Get Cleanable Decision Instance Report](#tag/Historic-Decision-Definition/operation/getCleanableHistoricDecisionInstanceReport)  method.
pub async fn get_cleanable_historic_decision_instance_report_count(configuration: &configuration::Configuration, params: GetCleanableHistoricDecisionInstanceReportCountParams) -> Result<models::CountResultDto, Error<GetCleanableHistoricDecisionInstanceReportCountError>> {

    let uri_str = format!("{}/history/decision-definition/cleanable-decision-instance-report/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.decision_definition_id_in {
        req_builder = req_builder.query(&[("decisionDefinitionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_definition_key_in {
        req_builder = req_builder.query(&[("decisionDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.compact {
        req_builder = req_builder.query(&[("compact", &param_value.to_string())]);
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


impl crate::error::ErrorEntity for GetCleanableHistoricDecisionInstanceReportError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetCleanableHistoricDecisionInstanceReportCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}
