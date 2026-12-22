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


/// struct for typed errors of method [`get_historic_incidents`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricIncidentsError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_incidents_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricIncidentsCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Queries for historic incidents that fulfill given parameters. The size of the result set can be retrieved by using the [Get Incident Count](#tag/Historic-Incident/operation/getHistoricIncidentsCount) method.
pub async fn get_historic_incidents(configuration: &configuration::Configuration, incident_id: Option<&str>, incident_type: Option<&str>, incident_message: Option<&str>, incident_message_like: Option<&str>, process_definition_id: Option<&str>, process_definition_key: Option<&str>, process_definition_key_in: Option<&str>, process_instance_id: Option<&str>, execution_id: Option<&str>, create_time_before: Option<chrono::DateTime<chrono::FixedOffset>>, create_time_after: Option<chrono::DateTime<chrono::FixedOffset>>, end_time_before: Option<chrono::DateTime<chrono::FixedOffset>>, end_time_after: Option<chrono::DateTime<chrono::FixedOffset>>, activity_id: Option<&str>, failed_activity_id: Option<&str>, cause_incident_id: Option<&str>, root_cause_incident_id: Option<&str>, configuration_filter: Option<&str>, history_configuration: Option<&str>, open: Option<bool>, resolved: Option<bool>, deleted: Option<bool>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, job_definition_id_in: Option<&str>, sort_by: Option<&str>, sort_order: Option<&str>, first_result: Option<i32>, max_results: Option<i32>) -> Result<Vec<models::HistoricIncidentDto>, Error<GetHistoricIncidentsError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_incident_id = incident_id;
    let p_query_incident_type = incident_type;
    let p_query_incident_message = incident_message;
    let p_query_incident_message_like = incident_message_like;
    let p_query_process_definition_id = process_definition_id;
    let p_query_process_definition_key = process_definition_key;
    let p_query_process_definition_key_in = process_definition_key_in;
    let p_query_process_instance_id = process_instance_id;
    let p_query_execution_id = execution_id;
    let p_query_create_time_before = create_time_before;
    let p_query_create_time_after = create_time_after;
    let p_query_end_time_before = end_time_before;
    let p_query_end_time_after = end_time_after;
    let p_query_activity_id = activity_id;
    let p_query_failed_activity_id = failed_activity_id;
    let p_query_cause_incident_id = cause_incident_id;
    let p_query_root_cause_incident_id = root_cause_incident_id;
    let p_query_configuration_filter = configuration_filter;
    let p_query_history_configuration = history_configuration;
    let p_query_open = open;
    let p_query_resolved = resolved;
    let p_query_deleted = deleted;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_job_definition_id_in = job_definition_id_in;
    let p_query_sort_by = sort_by;
    let p_query_sort_order = sort_order;
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;

    let uri_str = format!("{}/history/incident", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_incident_id {
        req_builder = req_builder.query(&[("incidentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incident_type {
        req_builder = req_builder.query(&[("incidentType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incident_message {
        req_builder = req_builder.query(&[("incidentMessage", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incident_message_like {
        req_builder = req_builder.query(&[("incidentMessageLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key_in {
        req_builder = req_builder.query(&[("processDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_create_time_before {
        req_builder = req_builder.query(&[("createTimeBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_create_time_after {
        req_builder = req_builder.query(&[("createTimeAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_end_time_before {
        req_builder = req_builder.query(&[("endTimeBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_end_time_after {
        req_builder = req_builder.query(&[("endTimeAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_activity_id {
        req_builder = req_builder.query(&[("activityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_failed_activity_id {
        req_builder = req_builder.query(&[("failedActivityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_cause_incident_id {
        req_builder = req_builder.query(&[("causeIncidentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_root_cause_incident_id {
        req_builder = req_builder.query(&[("rootCauseIncidentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_configuration_filter {
        req_builder = req_builder.query(&[("configuration", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_history_configuration {
        req_builder = req_builder.query(&[("historyConfiguration", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_open {
        req_builder = req_builder.query(&[("open", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_resolved {
        req_builder = req_builder.query(&[("resolved", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_deleted {
        req_builder = req_builder.query(&[("deleted", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_job_definition_id_in {
        req_builder = req_builder.query(&[("jobDefinitionIdIn", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricIncidentDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricIncidentDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetHistoricIncidentsError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for the number of historic incidents that fulfill the given parameters. Takes the same parameters as the [Get Incidents](#tag/Historic-Incident/operation/getHistoricIncidents) method.
pub async fn get_historic_incidents_count(configuration: &configuration::Configuration, incident_id: Option<&str>, incident_type: Option<&str>, incident_message: Option<&str>, incident_message_like: Option<&str>, process_definition_id: Option<&str>, process_definition_key: Option<&str>, process_definition_key_in: Option<&str>, process_instance_id: Option<&str>, execution_id: Option<&str>, create_time_before: Option<chrono::DateTime<chrono::FixedOffset>>, create_time_after: Option<chrono::DateTime<chrono::FixedOffset>>, end_time_before: Option<chrono::DateTime<chrono::FixedOffset>>, end_time_after: Option<chrono::DateTime<chrono::FixedOffset>>, activity_id: Option<&str>, failed_activity_id: Option<&str>, cause_incident_id: Option<&str>, root_cause_incident_id: Option<&str>, configuration_filter: Option<&str>, history_configuration: Option<&str>, open: Option<bool>, resolved: Option<bool>, deleted: Option<bool>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, job_definition_id_in: Option<&str>) -> Result<models::CountResultDto, Error<GetHistoricIncidentsCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_incident_id = incident_id;
    let p_query_incident_type = incident_type;
    let p_query_incident_message = incident_message;
    let p_query_incident_message_like = incident_message_like;
    let p_query_process_definition_id = process_definition_id;
    let p_query_process_definition_key = process_definition_key;
    let p_query_process_definition_key_in = process_definition_key_in;
    let p_query_process_instance_id = process_instance_id;
    let p_query_execution_id = execution_id;
    let p_query_create_time_before = create_time_before;
    let p_query_create_time_after = create_time_after;
    let p_query_end_time_before = end_time_before;
    let p_query_end_time_after = end_time_after;
    let p_query_activity_id = activity_id;
    let p_query_failed_activity_id = failed_activity_id;
    let p_query_cause_incident_id = cause_incident_id;
    let p_query_root_cause_incident_id = root_cause_incident_id;
    let p_query_configuration_filter = configuration_filter;
    let p_query_history_configuration = history_configuration;
    let p_query_open = open;
    let p_query_resolved = resolved;
    let p_query_deleted = deleted;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_job_definition_id_in = job_definition_id_in;

    let uri_str = format!("{}/history/incident/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_incident_id {
        req_builder = req_builder.query(&[("incidentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incident_type {
        req_builder = req_builder.query(&[("incidentType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incident_message {
        req_builder = req_builder.query(&[("incidentMessage", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incident_message_like {
        req_builder = req_builder.query(&[("incidentMessageLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key_in {
        req_builder = req_builder.query(&[("processDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_create_time_before {
        req_builder = req_builder.query(&[("createTimeBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_create_time_after {
        req_builder = req_builder.query(&[("createTimeAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_end_time_before {
        req_builder = req_builder.query(&[("endTimeBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_end_time_after {
        req_builder = req_builder.query(&[("endTimeAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_activity_id {
        req_builder = req_builder.query(&[("activityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_failed_activity_id {
        req_builder = req_builder.query(&[("failedActivityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_cause_incident_id {
        req_builder = req_builder.query(&[("causeIncidentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_root_cause_incident_id {
        req_builder = req_builder.query(&[("rootCauseIncidentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_configuration_filter {
        req_builder = req_builder.query(&[("configuration", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_history_configuration {
        req_builder = req_builder.query(&[("historyConfiguration", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_open {
        req_builder = req_builder.query(&[("open", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_resolved {
        req_builder = req_builder.query(&[("resolved", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_deleted {
        req_builder = req_builder.query(&[("deleted", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_job_definition_id_in {
        req_builder = req_builder.query(&[("jobDefinitionIdIn", &param_value.to_string())]);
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
        let entity: Option<GetHistoricIncidentsCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

