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

/// struct for passing parameters to the method [`clear_incident_annotation`]
#[derive(Clone, Debug)]
pub struct ClearIncidentAnnotationParams {
    /// The id of the incident to clear the annotation at.
    pub id: String
}

impl ClearIncidentAnnotationParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_incident`]
#[derive(Clone, Debug)]
pub struct GetIncidentParams {
    /// The id of the incident to be retrieved.
    pub id: String
}

impl GetIncidentParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_incidents`]
#[derive(Clone, Debug, Default)]
pub struct GetIncidentsParams {
    /// Restricts to incidents that have the given id.
    pub incident_id: Option<String>,
    /// Restricts to incidents that belong to the given incident type. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/incidents/#incident-types) for a list of incident types.
    pub incident_type: Option<String>,
    /// Restricts to incidents that have the given incident message.
    pub incident_message: Option<String>,
    /// Restricts to incidents that incidents message is a substring of the given value. The string can include the wildcard character '%' to express like-strategy: starts with (`string%`), ends with (`%string`) or contains (`%string%`).
    pub incident_message_like: Option<String>,
    /// Restricts to incidents that belong to a process definition with the given id.
    pub process_definition_id: Option<String>,
    /// Restricts to incidents that belong to a process definition with the given keys. Must be a comma-separated list.
    pub process_definition_key_in: Option<String>,
    /// Restricts to incidents that belong to a process instance with the given id.
    pub process_instance_id: Option<String>,
    /// Restricts to incidents that belong to an execution with the given id.
    pub execution_id: Option<String>,
    /// Restricts to incidents that have an incidentTimestamp date before the given date.  By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub incident_timestamp_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restricts to incidents that have an incidentTimestamp date after the given date.  By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub incident_timestamp_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restricts to incidents that belong to an activity with the given id.
    pub activity_id: Option<String>,
    /// Restricts to incidents that were created due to the failure of an activity with the given id.
    pub failed_activity_id: Option<String>,
    /// Restricts to incidents that have the given incident id as cause incident.
    pub cause_incident_id: Option<String>,
    /// Restricts to incidents that have the given incident id as root cause incident.
    pub root_cause_incident_id: Option<String>,
    /// Restricts to incidents that have the given parameter set as configuration.
    pub configuration_filter: Option<String>,
    /// Restricts to incidents that have one of the given comma-separated tenant ids.
    pub tenant_id_in: Option<String>,
    /// Restricts to incidents that have one of the given comma-separated job definition ids.
    pub job_definition_id_in: Option<String>,
    /// Sort the results lexicographically by a given criterion. Must be used in conjunction with the sortOrder parameter.
    pub sort_by: Option<String>,
    /// Sort the results in a given order. Values may be asc for ascending order or desc for descending order. Must be used in conjunction with the sortBy parameter.
    pub sort_order: Option<String>,
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>
}

/// struct for passing parameters to the method [`get_incidents_count`]
#[derive(Clone, Debug, Default)]
pub struct GetIncidentsCountParams {
    /// Restricts to incidents that have the given id.
    pub incident_id: Option<String>,
    /// Restricts to incidents that belong to the given incident type. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/incidents/#incident-types) for a list of incident types.
    pub incident_type: Option<String>,
    /// Restricts to incidents that have the given incident message.
    pub incident_message: Option<String>,
    /// Restricts to incidents that incidents message is a substring of the given value. The string can include the wildcard character '%' to express like-strategy: starts with (`string%`), ends with (`%string`) or contains (`%string%`).
    pub incident_message_like: Option<String>,
    /// Restricts to incidents that belong to a process definition with the given id.
    pub process_definition_id: Option<String>,
    /// Restricts to incidents that belong to a process definition with the given keys. Must be a comma-separated list.
    pub process_definition_key_in: Option<String>,
    /// Restricts to incidents that belong to a process instance with the given id.
    pub process_instance_id: Option<String>,
    /// Restricts to incidents that belong to an execution with the given id.
    pub execution_id: Option<String>,
    /// Restricts to incidents that have an incidentTimestamp date before the given date.  By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub incident_timestamp_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restricts to incidents that have an incidentTimestamp date after the given date.  By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub incident_timestamp_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restricts to incidents that belong to an activity with the given id.
    pub activity_id: Option<String>,
    /// Restricts to incidents that were created due to the failure of an activity with the given id.
    pub failed_activity_id: Option<String>,
    /// Restricts to incidents that have the given incident id as cause incident.
    pub cause_incident_id: Option<String>,
    /// Restricts to incidents that have the given incident id as root cause incident.
    pub root_cause_incident_id: Option<String>,
    /// Restricts to incidents that have the given parameter set as configuration.
    pub configuration_filter: Option<String>,
    /// Restricts to incidents that have one of the given comma-separated tenant ids.
    pub tenant_id_in: Option<String>,
    /// Restricts to incidents that have one of the given comma-separated job definition ids.
    pub job_definition_id_in: Option<String>
}

/// struct for passing parameters to the method [`resolve_incident`]
#[derive(Clone, Debug)]
pub struct ResolveIncidentParams {
    /// The id of the incident to be resolved.
    pub id: String
}

impl ResolveIncidentParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`set_incident_annotation`]
#[derive(Clone, Debug)]
pub struct SetIncidentAnnotationParams {
    /// The id of the incident to clear the annotation at.
    pub id: String,
    pub annotation_dto: Option<models::AnnotationDto>
}

impl SetIncidentAnnotationParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, annotation_dto: None }
    }
}


/// struct for typed errors of method [`clear_incident_annotation`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum ClearIncidentAnnotationError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_incident`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetIncidentError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_incidents`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetIncidentsError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_incidents_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetIncidentsCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`resolve_incident`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum ResolveIncidentError {
    Status404(models::ExceptionDto),
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`set_incident_annotation`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SetIncidentAnnotationError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Clears the annotation of an incident with given id.
pub async fn clear_incident_annotation(configuration: &configuration::Configuration, params: ClearIncidentAnnotationParams) -> Result<(), Error<ClearIncidentAnnotationError>> {

    let uri_str = format!("{}/incident/{id}/annotation", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::DELETE, &uri_str);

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

/// Retrieves an incident by ID.
pub async fn get_incident(configuration: &configuration::Configuration, params: GetIncidentParams) -> Result<models::IncidentDto, Error<GetIncidentError>> {

    let uri_str = format!("{}/incident/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::IncidentDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::IncidentDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for incidents that fulfill given parameters. The size of the result set can be retrieved by using the [Get Incident Count](#tag/Incident/operation/getIncidentsCount) method.
pub async fn get_incidents(configuration: &configuration::Configuration, params: GetIncidentsParams) -> Result<Vec<models::IncidentDto>, Error<GetIncidentsError>> {

    let uri_str = format!("{}/incident", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.incident_id {
        req_builder = req_builder.query(&[("incidentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_type {
        req_builder = req_builder.query(&[("incidentType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_message {
        req_builder = req_builder.query(&[("incidentMessage", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_message_like {
        req_builder = req_builder.query(&[("incidentMessageLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key_in {
        req_builder = req_builder.query(&[("processDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_timestamp_before {
        req_builder = req_builder.query(&[("incidentTimestampBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.incident_timestamp_after {
        req_builder = req_builder.query(&[("incidentTimestampAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.activity_id {
        req_builder = req_builder.query(&[("activityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.failed_activity_id {
        req_builder = req_builder.query(&[("failedActivityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.cause_incident_id {
        req_builder = req_builder.query(&[("causeIncidentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.root_cause_incident_id {
        req_builder = req_builder.query(&[("rootCauseIncidentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.configuration_filter {
        req_builder = req_builder.query(&[("configuration", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.job_definition_id_in {
        req_builder = req_builder.query(&[("jobDefinitionIdIn", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::IncidentDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::IncidentDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of incidents that fulfill given parameters. Takes the same parameters as the [Get Incidents](#tag/Incident/operation/getIncidents) method.
pub async fn get_incidents_count(configuration: &configuration::Configuration, params: GetIncidentsCountParams) -> Result<models::CountResultDto, Error<GetIncidentsCountError>> {

    let uri_str = format!("{}/incident/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.incident_id {
        req_builder = req_builder.query(&[("incidentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_type {
        req_builder = req_builder.query(&[("incidentType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_message {
        req_builder = req_builder.query(&[("incidentMessage", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_message_like {
        req_builder = req_builder.query(&[("incidentMessageLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key_in {
        req_builder = req_builder.query(&[("processDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_timestamp_before {
        req_builder = req_builder.query(&[("incidentTimestampBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.incident_timestamp_after {
        req_builder = req_builder.query(&[("incidentTimestampAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.activity_id {
        req_builder = req_builder.query(&[("activityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.failed_activity_id {
        req_builder = req_builder.query(&[("failedActivityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.cause_incident_id {
        req_builder = req_builder.query(&[("causeIncidentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.root_cause_incident_id {
        req_builder = req_builder.query(&[("rootCauseIncidentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.configuration_filter {
        req_builder = req_builder.query(&[("configuration", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.job_definition_id_in {
        req_builder = req_builder.query(&[("jobDefinitionIdIn", &param_value.to_string())]);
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

/// Resolves an incident with given id.
pub async fn resolve_incident(configuration: &configuration::Configuration, params: ResolveIncidentParams) -> Result<(), Error<ResolveIncidentError>> {

    let uri_str = format!("{}/incident/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::DELETE, &uri_str);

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

/// Sets the annotation of an incident with given id.
pub async fn set_incident_annotation(configuration: &configuration::Configuration, params: SetIncidentAnnotationParams) -> Result<(), Error<SetIncidentAnnotationError>> {

    let uri_str = format!("{}/incident/{id}/annotation", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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


impl crate::error::ErrorEntity for ClearIncidentAnnotationError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetIncidentError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetIncidentsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetIncidentsCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for ResolveIncidentError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SetIncidentAnnotationError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}
