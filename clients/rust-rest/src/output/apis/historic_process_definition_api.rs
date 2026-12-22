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

/// struct for passing parameters to the method [`get_cleanable_historic_process_instance_report`]
#[derive(Clone, Debug, Default)]
pub struct GetCleanableHistoricProcessInstanceReportParams {
    /// Filter by process definition ids. Must be a comma-separated list of process definition ids.
    pub process_definition_id_in: Option<String>,
    /// Filter by process definition keys. Must be a comma-separated list of process definition keys.
    pub process_definition_key_in: Option<String>,
    /// Filter by a comma-separated list of tenant ids. A process definition must have one of the given  tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include process definitions which belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Only include process instances which have more than zero finished instances. Value may only be `true`, as `false` is the default behavior.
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

/// struct for passing parameters to the method [`get_cleanable_historic_process_instance_report_count`]
#[derive(Clone, Debug, Default)]
pub struct GetCleanableHistoricProcessInstanceReportCountParams {
    /// Filter by process definition ids. Must be a comma-separated list of process definition ids.
    pub process_definition_id_in: Option<String>,
    /// Filter by process definition keys. Must be a comma-separated list of process definition keys.
    pub process_definition_key_in: Option<String>,
    /// Filter by a comma-separated list of tenant ids. A process definition must have one of the given  tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include process definitions which belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Only include process instances which have more than zero finished instances. Value may only be `true`, as `false` is the default behavior.
    pub compact: Option<bool>
}

/// struct for passing parameters to the method [`get_historic_activity_statistics`]
#[derive(Clone, Debug)]
pub struct GetHistoricActivityStatisticsParams {
    /// The id of the process definition.
    pub id: String,
    /// Whether to include the number of canceled activity instances in the result or not. Valid values are `true` or `false`. Default: `false`.
    pub canceled: Option<bool>,
    /// Whether to include the number of finished activity instances in the result or not. Valid values are `true` or `false`. Default: `false`.
    pub finished: Option<bool>,
    /// Whether to include the number of activity instances which completed a scope in the result or not. Valid values are `true` or `false`. Default: `false`.
    pub complete_scope: Option<bool>,
    /// Whether to include the number of incidents. Valid values are `true` or `false`. Default: `false`.
    pub incidents: Option<bool>,
    /// Restrict to process instances that were started before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/),  the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`,  e.g., `2013-01-23T14:42:45.000+0200`.
    pub started_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to process instances that were started after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/),  the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`,  e.g., `2013-01-23T14:42:45.000+0200`.
    pub started_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to process instances that were finished before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/),  the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`,  e.g., `2013-01-23T14:42:45.000+0200`.
    pub finished_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to process instances that were finished after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/),  the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`,  e.g., `2013-01-23T14:42:45.000+0200`.
    pub finished_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to process instances with the given IDs. The IDs must be provided as a comma- separated list.
    pub process_instance_id_in: Option<String>,
    /// Sort the results lexicographically by a given criterion. Must be used in conjunction with the sortOrder parameter.
    pub sort_by: Option<String>,
    /// Sort the results in a given order. Values may be asc for ascending order or desc for descending order. Must be used in conjunction with the sortBy parameter.
    pub sort_order: Option<String>
}

impl GetHistoricActivityStatisticsParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, canceled: None, finished: None, complete_scope: None, incidents: None, started_before: None, started_after: None, finished_before: None, finished_after: None, process_instance_id_in: None, sort_by: None, sort_order: None }
    }
}


/// struct for typed errors of method [`get_cleanable_historic_process_instance_report`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetCleanableHistoricProcessInstanceReportError {
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_cleanable_historic_process_instance_report_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetCleanableHistoricProcessInstanceReportCountError {
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_activity_statistics`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricActivityStatisticsError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Retrieves a report about a process definition and finished process instances relevant to history cleanup (see [History cleanup](https://docs.operaton.org/docs/documentation/user-guide/process-engine/history/history-cleanup)) so that you can tune the history time to live. These reports include the count of the finished historic process instances, cleanable process instances and basic process definition data - id, key, name and version. The size of the result set can be retrieved by using the [Get Cleanable Process Instance Report Count](#tag/Historic-Process-Definition/operation/getCleanableHistoricProcessInstanceReportCount) method.
pub async fn get_cleanable_historic_process_instance_report(configuration: &configuration::Configuration, params: GetCleanableHistoricProcessInstanceReportParams) -> Result<Vec<models::CleanableHistoricProcessInstanceReportResultDto>, Error<GetCleanableHistoricProcessInstanceReportError>> {

    let uri_str = format!("{}/history/process-definition/cleanable-process-instance-report", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.process_definition_id_in {
        req_builder = req_builder.query(&[("processDefinitionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key_in {
        req_builder = req_builder.query(&[("processDefinitionKeyIn", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::CleanableHistoricProcessInstanceReportResultDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::CleanableHistoricProcessInstanceReportResultDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of report results about a process definition and finished process instances relevant to history cleanup (see [History cleanup](https://docs.operaton.org/docs/documentation/user-guide/process-engine/history/history-cleanup)). Takes the same parameters as the [Get Cleanable Process Instance Report](#tag/Historic-Process-Definition/operation/getCleanableHistoricProcessInstanceReport) method.
pub async fn get_cleanable_historic_process_instance_report_count(configuration: &configuration::Configuration, params: GetCleanableHistoricProcessInstanceReportCountParams) -> Result<models::CountResultDto, Error<GetCleanableHistoricProcessInstanceReportCountError>> {

    let uri_str = format!("{}/history/process-definition/cleanable-process-instance-report/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.process_definition_id_in {
        req_builder = req_builder.query(&[("processDefinitionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key_in {
        req_builder = req_builder.query(&[("processDefinitionKeyIn", &param_value.to_string())]);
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

/// Retrieves historic statistics of a given process definition, grouped by activities. These statistics include the number of running activity instances and, optionally, the number of canceled activity instances, finished activity instances and activity instances which completed a scope (i.e., in BPMN 2.0 manner: a scope is completed by an activity instance when the activity instance consumed a token but did not emit a new token). **Note:** This only includes historic data.
pub async fn get_historic_activity_statistics(configuration: &configuration::Configuration, params: GetHistoricActivityStatisticsParams) -> Result<Vec<models::HistoricActivityStatisticsDto>, Error<GetHistoricActivityStatisticsError>> {

    let uri_str = format!("{}/history/process-definition/{id}/statistics", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.canceled {
        req_builder = req_builder.query(&[("canceled", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.finished {
        req_builder = req_builder.query(&[("finished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.complete_scope {
        req_builder = req_builder.query(&[("completeScope", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incidents {
        req_builder = req_builder.query(&[("incidents", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.started_before {
        req_builder = req_builder.query(&[("startedBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.started_after {
        req_builder = req_builder.query(&[("startedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.finished_before {
        req_builder = req_builder.query(&[("finishedBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.finished_after {
        req_builder = req_builder.query(&[("finishedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.process_instance_id_in {
        req_builder = req_builder.query(&[("processInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.sort_by {
        req_builder = req_builder.query(&[("sortBy", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.sort_order {
        req_builder = req_builder.query(&[("sortOrder", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricActivityStatisticsDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricActivityStatisticsDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}


impl crate::error::ErrorEntity for GetCleanableHistoricProcessInstanceReportError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetCleanableHistoricProcessInstanceReportCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetHistoricActivityStatisticsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}
