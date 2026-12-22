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

/// struct for passing parameters to the method [`delete_task_metrics`]
#[derive(Clone, Debug, Default)]
pub struct DeleteTaskMetricsParams {
    /// The date prior to which all task worker metrics should be deleted.
    pub date: Option<chrono::DateTime<chrono::FixedOffset>>
}

/// struct for passing parameters to the method [`get_metrics`]
#[derive(Clone, Debug)]
pub struct GetMetricsParams {
    /// The name of the metric.
    pub metrics_name: String,
    /// The start date (inclusive).
    pub start_date: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// The end date (exclusive).
    pub end_date: Option<chrono::DateTime<chrono::FixedOffset>>
}

impl GetMetricsParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(metrics_name: String) -> Self {
        Self { metrics_name, start_date: None, end_date: None }
    }
}

/// struct for passing parameters to the method [`interval`]
#[derive(Clone, Debug, Default)]
pub struct IntervalParams {
    /// The name of the metric.
    pub name: Option<String>,
    /// The name of the reporter (host), on which the metrics was logged. This will have value provided by the [hostname configuration property](https://docs.operaton.org/docs/documentation/reference/deployment-descriptors/tags/process-engine/#hostname).
    pub reporter: Option<String>,
    /// The start date (inclusive).
    pub start_date: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// The end date (exclusive).
    pub end_date: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>,
    /// The interval for which the metrics should be aggregated. Time unit is seconds. Default: The interval is set to 15 minutes (900 seconds).
    pub interval: Option<i64>,
    /// Aggregate metrics by reporter.
    pub aggregate_by_reporter: Option<String>
}


/// struct for typed errors of method [`delete_task_metrics`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteTaskMetricsError {
    Status403(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_metrics`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetMetricsError {
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`interval`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum IntervalError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Deletes all task worker metrics prior to the given date or all if no date is provided.
pub async fn delete_task_metrics(configuration: &configuration::Configuration, params: DeleteTaskMetricsParams) -> Result<(), Error<DeleteTaskMetricsError>> {

    let uri_str = format!("{}/metrics/task-worker", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::DELETE, &uri_str);

    if let Some(ref param_value) = params.date {
        req_builder = req_builder.query(&[("date", &crate::dates::format_date(param_value)?)]);
    }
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

/// Retrieves the `sum` (count) for a given metric.
pub async fn get_metrics(configuration: &configuration::Configuration, params: GetMetricsParams) -> Result<models::MetricsResultDto, Error<GetMetricsError>> {

    let uri_str = format!("{}/metrics/{metrics_name}/sum", configuration.base_path, metrics_name=crate::apis::path_segment(&params.metrics_name)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.start_date {
        req_builder = req_builder.query(&[("startDate", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.end_date {
        req_builder = req_builder.query(&[("endDate", &crate::dates::format_date(param_value)?)]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::MetricsResultDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::MetricsResultDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves a list of metrics, aggregated for a given interval.
pub async fn interval(configuration: &configuration::Configuration, params: IntervalParams) -> Result<Vec<models::MetricsIntervalResultDto>, Error<IntervalError>> {

    let uri_str = format!("{}/metrics", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.name {
        req_builder = req_builder.query(&[("name", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.reporter {
        req_builder = req_builder.query(&[("reporter", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.start_date {
        req_builder = req_builder.query(&[("startDate", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.end_date {
        req_builder = req_builder.query(&[("endDate", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.first_result {
        req_builder = req_builder.query(&[("firstResult", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.max_results {
        req_builder = req_builder.query(&[("maxResults", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.interval {
        req_builder = req_builder.query(&[("interval", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.aggregate_by_reporter {
        req_builder = req_builder.query(&[("aggregateByReporter", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::MetricsIntervalResultDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::MetricsIntervalResultDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}


impl crate::error::ErrorEntity for DeleteTaskMetricsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            403 => crate::http::parse_model(body).ok().map(Self::Status403),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetMetricsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for IntervalError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}
