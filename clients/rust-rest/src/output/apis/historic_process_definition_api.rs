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
pub async fn get_cleanable_historic_process_instance_report(configuration: &configuration::Configuration, process_definition_id_in: Option<&str>, process_definition_key_in: Option<&str>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, compact: Option<bool>, sort_by: Option<&str>, sort_order: Option<&str>, first_result: Option<i32>, max_results: Option<i32>) -> Result<Vec<models::CleanableHistoricProcessInstanceReportResultDto>, Error<GetCleanableHistoricProcessInstanceReportError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_process_definition_id_in = process_definition_id_in;
    let p_query_process_definition_key_in = process_definition_key_in;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_compact = compact;
    let p_query_sort_by = sort_by;
    let p_query_sort_order = sort_order;
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;

    let uri_str = format!("{}/history/process-definition/cleanable-process-instance-report", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_process_definition_id_in {
        req_builder = req_builder.query(&[("processDefinitionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key_in {
        req_builder = req_builder.query(&[("processDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_compact {
        req_builder = req_builder.query(&[("compact", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::CleanableHistoricProcessInstanceReportResultDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::CleanableHistoricProcessInstanceReportResultDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetCleanableHistoricProcessInstanceReportError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for the number of report results about a process definition and finished process instances relevant to history cleanup (see [History cleanup](https://docs.operaton.org/docs/documentation/user-guide/process-engine/history/history-cleanup)). Takes the same parameters as the [Get Cleanable Process Instance Report](#tag/Historic-Process-Definition/operation/getCleanableHistoricProcessInstanceReport) method.
pub async fn get_cleanable_historic_process_instance_report_count(configuration: &configuration::Configuration, process_definition_id_in: Option<&str>, process_definition_key_in: Option<&str>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, compact: Option<bool>) -> Result<models::CountResultDto, Error<GetCleanableHistoricProcessInstanceReportCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_process_definition_id_in = process_definition_id_in;
    let p_query_process_definition_key_in = process_definition_key_in;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_compact = compact;

    let uri_str = format!("{}/history/process-definition/cleanable-process-instance-report/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_process_definition_id_in {
        req_builder = req_builder.query(&[("processDefinitionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key_in {
        req_builder = req_builder.query(&[("processDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_compact {
        req_builder = req_builder.query(&[("compact", &param_value.to_string())]);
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
        let entity: Option<GetCleanableHistoricProcessInstanceReportCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves historic statistics of a given process definition, grouped by activities. These statistics include the number of running activity instances and, optionally, the number of canceled activity instances, finished activity instances and activity instances which completed a scope (i.e., in BPMN 2.0 manner: a scope is completed by an activity instance when the activity instance consumed a token but did not emit a new token). **Note:** This only includes historic data.
pub async fn get_historic_activity_statistics(configuration: &configuration::Configuration, id: &str, canceled: Option<bool>, finished: Option<bool>, complete_scope: Option<bool>, incidents: Option<bool>, started_before: Option<chrono::DateTime<chrono::FixedOffset>>, started_after: Option<chrono::DateTime<chrono::FixedOffset>>, finished_before: Option<chrono::DateTime<chrono::FixedOffset>>, finished_after: Option<chrono::DateTime<chrono::FixedOffset>>, process_instance_id_in: Option<&str>, sort_by: Option<&str>, sort_order: Option<&str>) -> Result<Vec<models::HistoricActivityStatisticsDto>, Error<GetHistoricActivityStatisticsError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_query_canceled = canceled;
    let p_query_finished = finished;
    let p_query_complete_scope = complete_scope;
    let p_query_incidents = incidents;
    let p_query_started_before = started_before;
    let p_query_started_after = started_after;
    let p_query_finished_before = finished_before;
    let p_query_finished_after = finished_after;
    let p_query_process_instance_id_in = process_instance_id_in;
    let p_query_sort_by = sort_by;
    let p_query_sort_order = sort_order;

    let uri_str = format!("{}/history/process-definition/{id}/statistics", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_canceled {
        req_builder = req_builder.query(&[("canceled", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_finished {
        req_builder = req_builder.query(&[("finished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_complete_scope {
        req_builder = req_builder.query(&[("completeScope", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incidents {
        req_builder = req_builder.query(&[("incidents", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_started_before {
        req_builder = req_builder.query(&[("startedBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_started_after {
        req_builder = req_builder.query(&[("startedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_finished_before {
        req_builder = req_builder.query(&[("finishedBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_finished_after {
        req_builder = req_builder.query(&[("finishedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_process_instance_id_in {
        req_builder = req_builder.query(&[("processInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_sort_by {
        req_builder = req_builder.query(&[("sortBy", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_sort_order {
        req_builder = req_builder.query(&[("sortOrder", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricActivityStatisticsDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricActivityStatisticsDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetHistoricActivityStatisticsError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

