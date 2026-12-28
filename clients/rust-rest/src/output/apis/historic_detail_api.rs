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

/// struct for passing parameters to the method [`get_historic_details`]
#[derive(Clone, Debug, Default)]
pub struct GetHistoricDetailsParams {
    /// Filter by process instance id.
    pub process_instance_id: Option<String>,
    /// Only include historic details which belong to one of the passed comma-separated process instance ids.
    pub process_instance_id_in: Option<String>,
    /// Filter by execution id.
    pub execution_id: Option<String>,
    /// Filter by task id.
    pub task_id: Option<String>,
    /// Filter by activity instance id.
    pub activity_instance_id: Option<String>,
    /// Filter by case instance id.
    pub case_instance_id: Option<String>,
    /// Filter by case execution id.
    pub case_execution_id: Option<String>,
    /// Filter by variable instance id.
    pub variable_instance_id: Option<String>,
    /// Only include historic details where the variable updates belong to one of the passed comma-separated list of variable types. A list of all supported variable types can be found [here](https://docs.operaton.org/docs/documentation/user-guide/process-engine/variables/#supported-variable-values). **Note:** All non-primitive variables are associated with the type `serializable`.
    pub variable_type_in: Option<String>,
    /// Filter by variable name like. Example usage: `variableNameLike(%operaton%)`. The query will match the names of variables in a case-insensitive way.
    pub variable_name_like: Option<String>,
    /// Filter by a comma-separated list of tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include historic details that belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Filter by a user operation id.
    pub user_operation_id: Option<String>,
    /// Only include `HistoricFormFields`. Value may only be `true`, as `false` is the default behavior.
    pub form_fields: Option<bool>,
    /// Only include `HistoricVariableUpdates`. Value may only be `true`, as `false` is the default behavior.
    pub variable_updates: Option<bool>,
    /// Excludes all task-related `HistoricDetails`, so only items which have no task id set will be selected. When this parameter is used together with `taskId`, this call is ignored and task details are not excluded. Value may only be `true`, as `false` is the default behavior.
    pub exclude_task_details: Option<bool>,
    /// Restrict to historic variable updates that contain only initial variable values. Value may only be `true`, as `false` is the default behavior.
    pub initial: Option<bool>,
    /// Restrict to historic details that occured before the given date (including the date). Default [format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., 2013-01-23T14:42:45.000+0200.
    pub occurred_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to historic details that occured after the given date (including the date). Default [format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., 2013-01-23T14:42:45.000+0200.
    pub occurred_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Sort the results lexicographically by a given criterion. Must be used in conjunction with the sortOrder parameter.
    pub sort_by: Option<String>,
    /// Sort the results in a given order. Values may be asc for ascending order or desc for descending order. Must be used in conjunction with the sortBy parameter.
    pub sort_order: Option<String>,
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>,
    /// Determines whether serializable variable values (typically variables that store custom Java objects) should be deserialized on server side (default `true`).  If set to `true`, a serializable variable will be deserialized on server side and transformed to JSON using [Jackson's](https://github.com/FasterXML/jackson) POJO/bean property introspection feature. Note that this requires the Java classes of the variable value to be on the REST API's classpath.  If set to `false`, a serializable variable will be returned in its serialized format. For example, a variable that is serialized as XML will be returned as a JSON string containing XML.  **Note:** While `true` is the default value for reasons of backward compatibility, we recommend setting this parameter to `false` when developing web applications that are independent of the Java process applications deployed to the engine.
    pub deserialize_values: Option<bool>
}

/// struct for passing parameters to the method [`get_historic_details_count`]
#[derive(Clone, Debug, Default)]
pub struct GetHistoricDetailsCountParams {
    /// Filter by process instance id.
    pub process_instance_id: Option<String>,
    /// Only include historic details which belong to one of the passed comma-separated process instance ids.
    pub process_instance_id_in: Option<String>,
    /// Filter by execution id.
    pub execution_id: Option<String>,
    /// Filter by task id.
    pub task_id: Option<String>,
    /// Filter by activity instance id.
    pub activity_instance_id: Option<String>,
    /// Filter by case instance id.
    pub case_instance_id: Option<String>,
    /// Filter by case execution id.
    pub case_execution_id: Option<String>,
    /// Filter by variable instance id.
    pub variable_instance_id: Option<String>,
    /// Only include historic details where the variable updates belong to one of the passed comma-separated list of variable types. A list of all supported variable types can be found [here](https://docs.operaton.org/docs/documentation/user-guide/process-engine/variables/#supported-variable-values). **Note:** All non-primitive variables are associated with the type `serializable`.
    pub variable_type_in: Option<String>,
    /// Filter by variable name like. Example usage: `variableNameLike(%operaton%)`. The query will match the names of variables in a case-insensitive way.
    pub variable_name_like: Option<String>,
    /// Filter by a comma-separated list of tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include historic details that belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Filter by a user operation id.
    pub user_operation_id: Option<String>,
    /// Only include `HistoricFormFields`. Value may only be `true`, as `false` is the default behavior.
    pub form_fields: Option<bool>,
    /// Only include `HistoricVariableUpdates`. Value may only be `true`, as `false` is the default behavior.
    pub variable_updates: Option<bool>,
    /// Excludes all task-related `HistoricDetails`, so only items which have no task id set will be selected. When this parameter is used together with `taskId`, this call is ignored and task details are not excluded. Value may only be `true`, as `false` is the default behavior.
    pub exclude_task_details: Option<bool>,
    /// Restrict to historic variable updates that contain only initial variable values. Value may only be `true`, as `false` is the default behavior.
    pub initial: Option<bool>,
    /// Restrict to historic details that occured before the given date (including the date). Default [format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., 2013-01-23T14:42:45.000+0200.
    pub occurred_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to historic details that occured after the given date (including the date). Default [format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., 2013-01-23T14:42:45.000+0200.
    pub occurred_after: Option<chrono::DateTime<chrono::FixedOffset>>
}

/// struct for passing parameters to the method [`historic_detail`]
#[derive(Clone, Debug)]
pub struct HistoricDetailParams {
    /// The id of the detail.
    pub id: String,
    /// Determines whether serializable variable values (typically variables that store custom Java objects) should be deserialized on server side (default `true`).  If set to `true`, a serializable variable will be deserialized on server side and transformed to JSON using [Jackson's](https://github.com/FasterXML/jackson) POJO/bean property introspection feature. Note that this requires the Java classes of the variable value to be on the REST API's classpath.  If set to `false`, a serializable variable will be returned in its serialized format. For example, a variable that is serialized as XML will be returned as a JSON string containing XML.  **Note:** While `true` is the default value for reasons of backward compatibility, we recommend setting this parameter to `false` when developing web applications that are independent of the Java process applications deployed to the engine.
    pub deserialize_value: Option<bool>
}

impl HistoricDetailParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, deserialize_value: None }
    }
}

/// struct for passing parameters to the method [`historic_detail_binary`]
#[derive(Clone, Debug)]
pub struct HistoricDetailBinaryParams {
    /// The id of the historic variable update.
    pub id: String
}

impl HistoricDetailBinaryParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`query_historic_details`]
#[derive(Clone, Debug, Default)]
pub struct QueryHistoricDetailsParams {
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>,
    /// Determines whether serializable variable values (typically variables that store custom Java objects) should be deserialized on server side (default `true`).  If set to `true`, a serializable variable will be deserialized on server side and transformed to JSON using [Jackson's](https://github.com/FasterXML/jackson) POJO/bean property introspection feature. Note that this requires the Java classes of the variable value to be on the REST API's classpath.  If set to `false`, a serializable variable will be returned in its serialized format. For example, a variable that is serialized as XML will be returned as a JSON string containing XML.  **Note:** While `true` is the default value for reasons of backward compatibility, we recommend setting this parameter to `false` when developing web applications that are independent of the Java process applications deployed to the engine.
    pub deserialize_values: Option<bool>,
    pub historic_detail_query_dto: Option<models::HistoricDetailQueryDto>
}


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
pub async fn get_historic_details(configuration: &configuration::Configuration, params: GetHistoricDetailsParams) -> Result<Vec<models::HistoricDetailDto>, Error<GetHistoricDetailsError>> {

    let uri_str = format!("{}/history/detail", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id_in {
        req_builder = req_builder.query(&[("processInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_id {
        req_builder = req_builder.query(&[("taskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_instance_id {
        req_builder = req_builder.query(&[("activityInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_execution_id {
        req_builder = req_builder.query(&[("caseExecutionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_instance_id {
        req_builder = req_builder.query(&[("variableInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_type_in {
        req_builder = req_builder.query(&[("variableTypeIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_name_like {
        req_builder = req_builder.query(&[("variableNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.user_operation_id {
        req_builder = req_builder.query(&[("userOperationId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.form_fields {
        req_builder = req_builder.query(&[("formFields", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_updates {
        req_builder = req_builder.query(&[("variableUpdates", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.exclude_task_details {
        req_builder = req_builder.query(&[("excludeTaskDetails", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.initial {
        req_builder = req_builder.query(&[("initial", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.occurred_before {
        req_builder = req_builder.query(&[("occurredBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.occurred_after {
        req_builder = req_builder.query(&[("occurredAfter", &crate::dates::format_date(param_value)?)]);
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
    if let Some(ref param_value) = params.deserialize_values {
        req_builder = req_builder.query(&[("deserializeValues", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricDetailDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricDetailDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of historic details that fulfill the given parameters. Takes the same parameters as the [Get Historic Details](#tag/Historic-Detail/operation/getHistoricDetails) method.
pub async fn get_historic_details_count(configuration: &configuration::Configuration, params: GetHistoricDetailsCountParams) -> Result<models::CountResultDto, Error<GetHistoricDetailsCountError>> {

    let uri_str = format!("{}/history/detail/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id_in {
        req_builder = req_builder.query(&[("processInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_id {
        req_builder = req_builder.query(&[("taskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_instance_id {
        req_builder = req_builder.query(&[("activityInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_execution_id {
        req_builder = req_builder.query(&[("caseExecutionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_instance_id {
        req_builder = req_builder.query(&[("variableInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_type_in {
        req_builder = req_builder.query(&[("variableTypeIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_name_like {
        req_builder = req_builder.query(&[("variableNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.user_operation_id {
        req_builder = req_builder.query(&[("userOperationId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.form_fields {
        req_builder = req_builder.query(&[("formFields", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_updates {
        req_builder = req_builder.query(&[("variableUpdates", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.exclude_task_details {
        req_builder = req_builder.query(&[("excludeTaskDetails", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.initial {
        req_builder = req_builder.query(&[("initial", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.occurred_before {
        req_builder = req_builder.query(&[("occurredBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.occurred_after {
        req_builder = req_builder.query(&[("occurredAfter", &crate::dates::format_date(param_value)?)]);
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

/// Retrieves a historic detail by id.
pub async fn historic_detail(configuration: &configuration::Configuration, params: HistoricDetailParams) -> Result<models::HistoricDetailDto, Error<HistoricDetailError>> {

    let uri_str = format!("{}/history/detail/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.deserialize_value {
        req_builder = req_builder.query(&[("deserializeValue", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::HistoricDetailDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::HistoricDetailDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the content of a historic variable update by id. Applicable for byte array and file variables.
pub async fn historic_detail_binary(configuration: &configuration::Configuration, params: HistoricDetailBinaryParams) -> Result<reqwest::Response, Error<HistoricDetailBinaryError>> {

    let uri_str = format!("{}/history/detail/{id}/data", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        Ok(resp)
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for historic details that fulfill the given parameters. This method is slightly more powerful than the [Get Historic Details](#tag/Historic-Detail/operation/getHistoricDetails) method because it allows sorting by multiple parameters. The size of the result set can be retrieved by using the [Get Historic Detail Count](#tag/Historic-Detail/operation/getHistoricDetailsCount) method.
pub async fn query_historic_details(configuration: &configuration::Configuration, params: QueryHistoricDetailsParams) -> Result<Vec<models::HistoricDetailDto>, Error<QueryHistoricDetailsError>> {

    let uri_str = format!("{}/history/detail", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref param_value) = params.first_result {
        req_builder = req_builder.query(&[("firstResult", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.max_results {
        req_builder = req_builder.query(&[("maxResults", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.deserialize_values {
        req_builder = req_builder.query(&[("deserializeValues", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.historic_detail_query_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricDetailDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricDetailDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}


impl crate::error::ErrorEntity for GetHistoricDetailsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetHistoricDetailsCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for HistoricDetailError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for HistoricDetailBinaryError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryHistoricDetailsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}
