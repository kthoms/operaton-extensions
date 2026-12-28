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

/// struct for passing parameters to the method [`delete_historic_variable_instance`]
#[derive(Clone, Debug)]
pub struct DeleteHistoricVariableInstanceParams {
    /// The id of the variable instance.
    pub id: String
}

impl DeleteHistoricVariableInstanceParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_historic_variable_instance`]
#[derive(Clone, Debug)]
pub struct GetHistoricVariableInstanceParams {
    /// The id of the variable instance.
    pub id: String,
    /// Determines whether serializable variable values (typically variables that store custom Java objects) should be deserialized on server side (default `true`).  If set to `true`, a serializable variable will be deserialized on server side and transformed to JSON using [Jackson's](https://github.com/FasterXML/jackson) POJO/bean property introspection feature. Note that this requires the Java classes of the variable value to be on the REST API's classpath.  If set to `false`, a serializable variable will be returned in its serialized format. For example, a variable that is serialized as XML will be returned as a JSON string containing XML.  **Note:** While `true` is the default value for reasons of backward compatibility, we recommend setting this parameter to `false` when developing web applications that are independent of the Java process applications deployed to the engine.
    pub deserialize_values: Option<bool>
}

impl GetHistoricVariableInstanceParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, deserialize_values: None }
    }
}

/// struct for passing parameters to the method [`get_historic_variable_instance_binary`]
#[derive(Clone, Debug)]
pub struct GetHistoricVariableInstanceBinaryParams {
    /// The id of the variable instance.
    pub id: String
}

impl GetHistoricVariableInstanceBinaryParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_historic_variable_instances`]
#[derive(Clone, Debug, Default)]
pub struct GetHistoricVariableInstancesParams {
    /// Filter by variable name.
    pub variable_name: Option<String>,
    /// Restrict to variables with a name like the parameter.
    pub variable_name_like: Option<String>,
    /// Filter by variable value. Is treated as a `String` object on server side.
    pub variable_value: Option<serde_json::Value>,
    /// Match the variable name provided in `variableName` and `variableNameLike` case- insensitively. If set to `true` **variableName** and **variablename** are treated as equal.
    pub variable_names_ignore_case: Option<bool>,
    /// Match the variable value provided in `variableValue` case-insensitively. If set to `true` **variableValue** and **variablevalue** are treated as equal.
    pub variable_values_ignore_case: Option<bool>,
    /// Only include historic variable instances which belong to one of the passed and comma- separated variable types. A list of all supported variable types can be found [here](https://docs.operaton.org/docs/documentation/user-guide/process-engine/variables/#supported-variable-values). **Note:** All non-primitive variables are associated with the type 'serializable'.
    pub variable_type_in: Option<String>,
    /// Include variables that has already been deleted during the execution.
    pub include_deleted: Option<bool>,
    /// Filter by the process instance the variable belongs to.
    pub process_instance_id: Option<String>,
    /// Only include historic variable instances which belong to one of the passed and comma-separated process instance ids.
    pub process_instance_id_in: Option<String>,
    /// Filter by the process definition the variable belongs to.
    pub process_definition_id: Option<String>,
    /// Filter by a key of the process definition the variable belongs to.
    pub process_definition_key: Option<String>,
    /// Only include historic variable instances which belong to one of the passed and and comma-separated execution ids.
    pub execution_id_in: Option<String>,
    /// Filter by the case instance the variable belongs to.
    pub case_instance_id: Option<String>,
    /// Only include historic variable instances which belong to one of the passed and and comma-separated case execution ids.
    pub case_execution_id_in: Option<String>,
    /// Only include historic variable instances which belong to one of the passed and and comma-separated case activity ids.
    pub case_activity_id_in: Option<String>,
    /// Only include historic variable instances which belong to one of the passed and and comma-separated task ids.
    pub task_id_in: Option<String>,
    /// Only include historic variable instances which belong to one of the passed and and comma-separated activity instance ids.
    pub activity_instance_id_in: Option<String>,
    /// Only include historic variable instances which belong to one of the passed and comma- separated tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include historic variable instances that belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Only include historic variable instances which belong to one of the passed and comma-separated variable names.
    pub variable_name_in: Option<String>,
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

/// struct for passing parameters to the method [`get_historic_variable_instances_count`]
#[derive(Clone, Debug, Default)]
pub struct GetHistoricVariableInstancesCountParams {
    /// Filter by variable name.
    pub variable_name: Option<String>,
    /// Restrict to variables with a name like the parameter.
    pub variable_name_like: Option<String>,
    /// Filter by variable value. Is treated as a `String` object on server side.
    pub variable_value: Option<serde_json::Value>,
    /// Match the variable name provided in `variableName` and `variableNameLike` case- insensitively. If set to `true` **variableName** and **variablename** are treated as equal.
    pub variable_names_ignore_case: Option<bool>,
    /// Match the variable value provided in `variableValue` case-insensitively. If set to `true` **variableValue** and **variablevalue** are treated as equal.
    pub variable_values_ignore_case: Option<bool>,
    /// Only include historic variable instances which belong to one of the passed and comma- separated variable types. A list of all supported variable types can be found [here](https://docs.operaton.org/docs/documentation/user-guide/process-engine/variables/#supported-variable-values). **Note:** All non-primitive variables are associated with the type 'serializable'.
    pub variable_type_in: Option<String>,
    /// Include variables that has already been deleted during the execution.
    pub include_deleted: Option<bool>,
    /// Filter by the process instance the variable belongs to.
    pub process_instance_id: Option<String>,
    /// Only include historic variable instances which belong to one of the passed and comma-separated process instance ids.
    pub process_instance_id_in: Option<String>,
    /// Filter by the process definition the variable belongs to.
    pub process_definition_id: Option<String>,
    /// Filter by a key of the process definition the variable belongs to.
    pub process_definition_key: Option<String>,
    /// Only include historic variable instances which belong to one of the passed and and comma-separated execution ids.
    pub execution_id_in: Option<String>,
    /// Filter by the case instance the variable belongs to.
    pub case_instance_id: Option<String>,
    /// Only include historic variable instances which belong to one of the passed and and comma-separated case execution ids.
    pub case_execution_id_in: Option<String>,
    /// Only include historic variable instances which belong to one of the passed and and comma-separated case activity ids.
    pub case_activity_id_in: Option<String>,
    /// Only include historic variable instances which belong to one of the passed and and comma-separated task ids.
    pub task_id_in: Option<String>,
    /// Only include historic variable instances which belong to one of the passed and and comma-separated activity instance ids.
    pub activity_instance_id_in: Option<String>,
    /// Only include historic variable instances which belong to one of the passed and comma- separated tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include historic variable instances that belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Only include historic variable instances which belong to one of the passed and comma-separated variable names.
    pub variable_name_in: Option<String>
}

/// struct for passing parameters to the method [`query_historic_variable_instances`]
#[derive(Clone, Debug, Default)]
pub struct QueryHistoricVariableInstancesParams {
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>,
    /// Determines whether serializable variable values (typically variables that store custom Java objects) should be deserialized on server side (default `true`).  If set to `true`, a serializable variable will be deserialized on server side and transformed to JSON using [Jackson's](https://github.com/FasterXML/jackson) POJO/bean property introspection feature. Note that this requires the Java classes of the variable value to be on the REST API's classpath.  If set to `false`, a serializable variable will be returned in its serialized format. For example, a variable that is serialized as XML will be returned as a JSON string containing XML.  **Note:** While `true` is the default value for reasons of backward compatibility, we recommend setting this parameter to `false` when developing web applications that are independent of the Java process applications deployed to the engine.
    pub deserialize_values: Option<bool>,
    pub historic_variable_instance_query_dto: Option<models::HistoricVariableInstanceQueryDto>
}

/// struct for passing parameters to the method [`query_historic_variable_instances_count`]
#[derive(Clone, Debug, Default)]
pub struct QueryHistoricVariableInstancesCountParams {
    pub historic_variable_instance_query_dto: Option<models::HistoricVariableInstanceQueryDto>
}


/// struct for typed errors of method [`delete_historic_variable_instance`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteHistoricVariableInstanceError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_variable_instance`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricVariableInstanceError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_variable_instance_binary`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricVariableInstanceBinaryError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_variable_instances`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricVariableInstancesError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_variable_instances_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricVariableInstancesCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_historic_variable_instances`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryHistoricVariableInstancesError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_historic_variable_instances_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryHistoricVariableInstancesCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Deletes a historic variable instance by id.
pub async fn delete_historic_variable_instance(configuration: &configuration::Configuration, params: DeleteHistoricVariableInstanceParams) -> Result<(), Error<DeleteHistoricVariableInstanceError>> {

    let uri_str = format!("{}/history/variable-instance/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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

/// Retrieves a historic variable by id.
pub async fn get_historic_variable_instance(configuration: &configuration::Configuration, params: GetHistoricVariableInstanceParams) -> Result<models::HistoricVariableInstanceDto, Error<GetHistoricVariableInstanceError>> {

    let uri_str = format!("{}/history/variable-instance/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::HistoricVariableInstanceDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::HistoricVariableInstanceDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the content of a historic variable by id. Applicable for variables that are serialized as binary data.
pub async fn get_historic_variable_instance_binary(configuration: &configuration::Configuration, params: GetHistoricVariableInstanceBinaryParams) -> Result<reqwest::Response, Error<GetHistoricVariableInstanceBinaryError>> {

    let uri_str = format!("{}/history/variable-instance/{id}/data", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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

/// Queries for historic variable instances that fulfill the given parameters. The size of the result set can be retrieved by using the [Get Variable Instance Count](#tag/Historic-Variable-Instance/operation/getHistoricVariableInstancesCount) method.
pub async fn get_historic_variable_instances(configuration: &configuration::Configuration, params: GetHistoricVariableInstancesParams) -> Result<Vec<models::HistoricVariableInstanceDto>, Error<GetHistoricVariableInstancesError>> {

    let uri_str = format!("{}/history/variable-instance", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.variable_name {
        req_builder = req_builder.query(&[("variableName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_name_like {
        req_builder = req_builder.query(&[("variableNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_value {
        req_builder = req_builder.query(&[("variableValue", &crate::http::query_value(param_value)?)]);
    }
    if let Some(ref param_value) = params.variable_names_ignore_case {
        req_builder = req_builder.query(&[("variableNamesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_values_ignore_case {
        req_builder = req_builder.query(&[("variableValuesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_type_in {
        req_builder = req_builder.query(&[("variableTypeIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.include_deleted {
        req_builder = req_builder.query(&[("includeDeleted", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id_in {
        req_builder = req_builder.query(&[("processInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.execution_id_in {
        req_builder = req_builder.query(&[("executionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_execution_id_in {
        req_builder = req_builder.query(&[("caseExecutionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_activity_id_in {
        req_builder = req_builder.query(&[("caseActivityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_id_in {
        req_builder = req_builder.query(&[("taskIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_instance_id_in {
        req_builder = req_builder.query(&[("activityInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_name_in {
        req_builder = req_builder.query(&[("variableNameIn", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricVariableInstanceDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricVariableInstanceDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of historic variable instances that fulfill the given parameters. Takes the same parameters as the [Get Variable Instances](#tag/Historic-Variable-Instance/operation/getHistoricVariableInstances) method.
pub async fn get_historic_variable_instances_count(configuration: &configuration::Configuration, params: GetHistoricVariableInstancesCountParams) -> Result<models::CountResultDto, Error<GetHistoricVariableInstancesCountError>> {

    let uri_str = format!("{}/history/variable-instance/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.variable_name {
        req_builder = req_builder.query(&[("variableName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_name_like {
        req_builder = req_builder.query(&[("variableNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_value {
        req_builder = req_builder.query(&[("variableValue", &crate::http::query_value(param_value)?)]);
    }
    if let Some(ref param_value) = params.variable_names_ignore_case {
        req_builder = req_builder.query(&[("variableNamesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_values_ignore_case {
        req_builder = req_builder.query(&[("variableValuesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_type_in {
        req_builder = req_builder.query(&[("variableTypeIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.include_deleted {
        req_builder = req_builder.query(&[("includeDeleted", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id_in {
        req_builder = req_builder.query(&[("processInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.execution_id_in {
        req_builder = req_builder.query(&[("executionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_execution_id_in {
        req_builder = req_builder.query(&[("caseExecutionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_activity_id_in {
        req_builder = req_builder.query(&[("caseActivityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_id_in {
        req_builder = req_builder.query(&[("taskIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_instance_id_in {
        req_builder = req_builder.query(&[("activityInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_name_in {
        req_builder = req_builder.query(&[("variableNameIn", &param_value.to_string())]);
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

/// Queries for historic variable instances that fulfill the given parameters. This method is slightly more powerful than the [Get Variable Instances](#tag/Historic-Variable-Instance/operation/getHistoricVariableInstances) method because it allows filtering by variable values of the different types `String`, `Number` or `Boolean`.
pub async fn query_historic_variable_instances(configuration: &configuration::Configuration, params: QueryHistoricVariableInstancesParams) -> Result<Vec<models::HistoricVariableInstanceDto>, Error<QueryHistoricVariableInstancesError>> {

    let uri_str = format!("{}/history/variable-instance", configuration.base_path);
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
    req_builder = req_builder.json(&params.historic_variable_instance_query_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricVariableInstanceDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricVariableInstanceDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for historic variable instances that fulfill the given parameters. This method takes the same message body as the [Get Variable Instances (POST)](#tag/Historic-Variable-Instance/operation/queryHistoricVariableInstances) method and therefore it is more powerful regarding variable values than the [Get Variable Instance Count](#tag/Historic-Variable-Instance/operation/getHistoricVariableInstancesCount) method.
pub async fn query_historic_variable_instances_count(configuration: &configuration::Configuration, params: QueryHistoricVariableInstancesCountParams) -> Result<models::CountResultDto, Error<QueryHistoricVariableInstancesCountError>> {

    let uri_str = format!("{}/history/variable-instance/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.historic_variable_instance_query_dto);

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


impl crate::error::ErrorEntity for DeleteHistoricVariableInstanceError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetHistoricVariableInstanceError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetHistoricVariableInstanceBinaryError {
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

impl crate::error::ErrorEntity for GetHistoricVariableInstancesError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetHistoricVariableInstancesCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryHistoricVariableInstancesError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryHistoricVariableInstancesCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}
