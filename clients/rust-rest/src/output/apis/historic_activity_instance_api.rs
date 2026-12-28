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

/// struct for passing parameters to the method [`get_historic_activity_instance`]
#[derive(Clone, Debug)]
pub struct GetHistoricActivityInstanceParams {
    /// The id of the historic activity instance to be retrieved.
    pub id: String
}

impl GetHistoricActivityInstanceParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_historic_activity_instances`]
#[derive(Clone, Debug, Default)]
pub struct GetHistoricActivityInstancesParams {
    /// Sort the results lexicographically by a given criterion. Must be used in conjunction with the sortOrder parameter.
    pub sort_by: Option<String>,
    /// Sort the results in a given order. Values may be asc for ascending order or desc for descending order. Must be used in conjunction with the sortBy parameter.
    pub sort_order: Option<String>,
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>,
    /// Filter by activity instance id.
    pub activity_instance_id: Option<String>,
    /// Filter by process instance id.
    pub process_instance_id: Option<String>,
    /// Filter by process definition id.
    pub process_definition_id: Option<String>,
    /// Filter by the id of the execution that executed the activity instance.
    pub execution_id: Option<String>,
    /// Filter by the activity id (according to BPMN 2.0 XML).
    pub activity_id: Option<String>,
    /// Filter by the activity name (according to BPMN 2.0 XML).
    pub activity_name: Option<String>,
    /// Filter by activity type.
    pub activity_type: Option<String>,
    /// Only include activity instances that are user tasks and assigned to a given user.
    pub task_assignee: Option<String>,
    /// Only include finished activity instances. Value may only be `true`, as `false` behaves the same as when the property is not set.
    pub finished: Option<bool>,
    /// Only include unfinished activity instances. Value may only be `true`, as `false` behaves the same as when the property is not set.
    pub unfinished: Option<bool>,
    /// Only include canceled activity instances. Value may only be `true`, as `false` behaves the same as when the property is not set.
    pub canceled: Option<bool>,
    /// Only include activity instances which completed a scope. Value may only be `true`, as `false` behaves the same as when the property is not set.
    pub complete_scope: Option<bool>,
    /// Restrict to instances that were started before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub started_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that were started after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub started_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that were finished before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub finished_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that were finished after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub finished_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Filter by a comma-separated list of ids. An activity instance must have one of the given tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include historic activity instances that belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>
}

/// struct for passing parameters to the method [`get_historic_activity_instances_count`]
#[derive(Clone, Debug, Default)]
pub struct GetHistoricActivityInstancesCountParams {
    /// Filter by activity instance id.
    pub activity_instance_id: Option<String>,
    /// Filter by process instance id.
    pub process_instance_id: Option<String>,
    /// Filter by process definition id.
    pub process_definition_id: Option<String>,
    /// Filter by the id of the execution that executed the activity instance.
    pub execution_id: Option<String>,
    /// Filter by the activity id (according to BPMN 2.0 XML).
    pub activity_id: Option<String>,
    /// Filter by the activity name (according to BPMN 2.0 XML).
    pub activity_name: Option<String>,
    /// Filter by activity type.
    pub activity_type: Option<String>,
    /// Only include activity instances that are user tasks and assigned to a given user.
    pub task_assignee: Option<String>,
    /// Only include finished activity instances. Value may only be `true`, as `false` behaves the same as when the property is not set.
    pub finished: Option<bool>,
    /// Only include unfinished activity instances. Value may only be `true`, as `false` behaves the same as when the property is not set.
    pub unfinished: Option<bool>,
    /// Only include canceled activity instances. Value may only be `true`, as `false` behaves the same as when the property is not set.
    pub canceled: Option<bool>,
    /// Only include activity instances which completed a scope. Value may only be `true`, as `false` behaves the same as when the property is not set.
    pub complete_scope: Option<bool>,
    /// Restrict to instances that were started before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub started_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that were started after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub started_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that were finished before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub finished_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that were finished after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub finished_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Filter by a comma-separated list of ids. An activity instance must have one of the given tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include historic activity instances that belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>
}

/// struct for passing parameters to the method [`query_historic_activity_instances`]
#[derive(Clone, Debug, Default)]
pub struct QueryHistoricActivityInstancesParams {
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>,
    pub historic_activity_instance_query_dto: Option<models::HistoricActivityInstanceQueryDto>
}

/// struct for passing parameters to the method [`query_historic_activity_instances_count`]
#[derive(Clone, Debug, Default)]
pub struct QueryHistoricActivityInstancesCountParams {
    pub historic_activity_instance_query_dto: Option<models::HistoricActivityInstanceQueryDto>
}


/// struct for typed errors of method [`get_historic_activity_instance`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricActivityInstanceError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_activity_instances`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricActivityInstancesError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_activity_instances_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricActivityInstancesCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_historic_activity_instances`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryHistoricActivityInstancesError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_historic_activity_instances_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryHistoricActivityInstancesCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Retrieves a historic activity instance by id, according to the `HistoricActivityInstance` interface in the engine.
pub async fn get_historic_activity_instance(configuration: &configuration::Configuration, params: GetHistoricActivityInstanceParams) -> Result<models::HistoricActivityInstanceDto, Error<GetHistoricActivityInstanceError>> {

    let uri_str = format!("{}/history/activity-instance/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::HistoricActivityInstanceDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::HistoricActivityInstanceDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for historic activity instances that fulfill the given parameters. The size of the result set can be retrieved by using the [Get Historic Activity Instance Count](#tag/Historic-Activity-Instance/operation/getHistoricActivityInstancesCount) method.
pub async fn get_historic_activity_instances(configuration: &configuration::Configuration, params: GetHistoricActivityInstancesParams) -> Result<Vec<models::HistoricActivityInstanceDto>, Error<GetHistoricActivityInstancesError>> {

    let uri_str = format!("{}/history/activity-instance", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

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
    if let Some(ref param_value) = params.activity_instance_id {
        req_builder = req_builder.query(&[("activityInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_id {
        req_builder = req_builder.query(&[("activityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_name {
        req_builder = req_builder.query(&[("activityName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_type {
        req_builder = req_builder.query(&[("activityType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_assignee {
        req_builder = req_builder.query(&[("taskAssignee", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.finished {
        req_builder = req_builder.query(&[("finished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.unfinished {
        req_builder = req_builder.query(&[("unfinished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.canceled {
        req_builder = req_builder.query(&[("canceled", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.complete_scope {
        req_builder = req_builder.query(&[("completeScope", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricActivityInstanceDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricActivityInstanceDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of historic activity instances that fulfill the given parameters. Takes the same parameters as the [Get Historic Activity Instance](#tag/Historic-Activity-Instance/operation/getHistoricActivityInstances)  method.
pub async fn get_historic_activity_instances_count(configuration: &configuration::Configuration, params: GetHistoricActivityInstancesCountParams) -> Result<models::CountResultDto, Error<GetHistoricActivityInstancesCountError>> {

    let uri_str = format!("{}/history/activity-instance/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.activity_instance_id {
        req_builder = req_builder.query(&[("activityInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_id {
        req_builder = req_builder.query(&[("activityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_name {
        req_builder = req_builder.query(&[("activityName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_type {
        req_builder = req_builder.query(&[("activityType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_assignee {
        req_builder = req_builder.query(&[("taskAssignee", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.finished {
        req_builder = req_builder.query(&[("finished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.unfinished {
        req_builder = req_builder.query(&[("unfinished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.canceled {
        req_builder = req_builder.query(&[("canceled", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.complete_scope {
        req_builder = req_builder.query(&[("completeScope", &param_value.to_string())]);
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

/// Queries for historic activity instances that fulfill the given parameters. The size of the result set can be retrieved by using the [Get Historic Activity Instance Count](#tag/Historic-Activity-Instance/operation/getHistoricActivityInstancesCount) method.
pub async fn query_historic_activity_instances(configuration: &configuration::Configuration, params: QueryHistoricActivityInstancesParams) -> Result<Vec<models::HistoricActivityInstanceDto>, Error<QueryHistoricActivityInstancesError>> {

    let uri_str = format!("{}/history/activity-instance", configuration.base_path);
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
    req_builder = req_builder.json(&params.historic_activity_instance_query_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricActivityInstanceDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricActivityInstanceDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of historic activity instances that fulfill the given parameters.
pub async fn query_historic_activity_instances_count(configuration: &configuration::Configuration, params: QueryHistoricActivityInstancesCountParams) -> Result<models::CountResultDto, Error<QueryHistoricActivityInstancesCountError>> {

    let uri_str = format!("{}/history/activity-instance/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.historic_activity_instance_query_dto);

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


impl crate::error::ErrorEntity for GetHistoricActivityInstanceError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetHistoricActivityInstancesError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetHistoricActivityInstancesCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryHistoricActivityInstancesError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryHistoricActivityInstancesCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}
