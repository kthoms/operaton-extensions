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

/// struct for passing parameters to the method [`delete_task_variable`]
#[derive(Clone, Debug)]
pub struct DeleteTaskVariableParams {
    /// The id of the task to delete the variable from.
    pub id: String,
    /// The name of the variable to be removed.
    pub var_name: String
}

impl DeleteTaskVariableParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String, var_name: String) -> Self {
        Self { id, var_name }
    }
}

/// struct for passing parameters to the method [`get_task_variable`]
#[derive(Clone, Debug)]
pub struct GetTaskVariableParams {
    /// The id of the task to retrieve the variable from.
    pub id: String,
    /// The name of the variable to get.
    pub var_name: String,
    /// Determines whether serializable variable values (typically variables that store custom Java objects) should be deserialized on the server side (default `true`).  If set to `true`, a serializable variable will be deserialized on server side and transformed to JSON using [Jackson's](https://github.com/FasterXML/jackson) POJO/bean property introspection feature. Note that this requires the Java classes of the variable value to be on the REST API's classpath.  If set to `false`, a serializable variable will be returned in its serialized format. For example, a variable that is serialized as XML will be returned as a JSON string containing XML.  Note: While `true` is the default value for reasons of backward compatibility, we recommend setting this parameter to `false` when developing web applications that are independent of the Java process applications deployed to the engine.
    pub deserialize_value: Option<bool>
}

impl GetTaskVariableParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String, var_name: String) -> Self {
        Self { id, var_name, deserialize_value: None }
    }
}

/// struct for passing parameters to the method [`get_task_variable_binary`]
#[derive(Clone, Debug)]
pub struct GetTaskVariableBinaryParams {
    /// The id of the task to retrieve the variable for.
    pub id: String,
    /// The name of the variable to retrieve.
    pub var_name: String
}

impl GetTaskVariableBinaryParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String, var_name: String) -> Self {
        Self { id, var_name }
    }
}

/// struct for passing parameters to the method [`get_task_variables`]
#[derive(Clone, Debug)]
pub struct GetTaskVariablesParams {
    /// The id of the task to retrieve the variables from.
    pub id: String,
    /// Determines whether serializable variable values (typically variables that store custom Java objects) should be deserialized on the server side (default `true`). If set to `true`, a serializable variable will be deserialized on server side and transformed to JSON using [Jackson's](https://github.com/FasterXML/jackson) POJO/bean property introspection feature. Note that this requires the Java classes of the variable value to be on the REST API's classpath.  If set to `false`, a serializable variable will be returned in its serialized format. For example, a variable that is serialized as XML will be returned as a JSON string containing XML.  Note: While `true` is the default value for reasons of backward compatibility, we recommend setting this parameter to `false` when developing web applications that are independent of the Java process applications deployed to the engine.
    pub deserialize_values: Option<bool>
}

impl GetTaskVariablesParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, deserialize_values: None }
    }
}

/// struct for passing parameters to the method [`modify_task_variables`]
#[derive(Clone, Debug)]
pub struct ModifyTaskVariablesParams {
    /// The id of the task to set variables for.
    pub id: String,
    pub patch_variables_dto: Option<models::PatchVariablesDto>
}

impl ModifyTaskVariablesParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, patch_variables_dto: None }
    }
}

/// struct for passing parameters to the method [`put_task_variable`]
#[derive(Clone, Debug)]
pub struct PutTaskVariableParams {
    /// The id of the task to set the variable for.
    pub id: String,
    /// The name of the variable to set.
    pub var_name: String,
    pub variable_value_dto: Option<models::VariableValueDto>
}

impl PutTaskVariableParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String, var_name: String) -> Self {
        Self { id, var_name, variable_value_dto: None }
    }
}

/// struct for passing parameters to the method [`set_binary_task_variable`]
#[derive(Clone, Debug)]
pub struct SetBinaryTaskVariableParams {
    /// The id of the task to retrieve the variable for.
    pub id: String,
    /// The name of the variable to retrieve.
    pub var_name: String,
    /// The binary data to be set. For File variables, this multipart can contain the filename, binary value and MIME type of the file variable to be set Only the filename is mandatory.
    pub data: Option<crate::upload::Upload>,
    /// The name of the variable type. Either Bytes for a byte array variable or File for a file variable.
    pub value_type: Option<String>
}

impl SetBinaryTaskVariableParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String, var_name: String) -> Self {
        Self { id, var_name, data: None, value_type: None }
    }
}


/// struct for typed errors of method [`delete_task_variable`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteTaskVariableError {
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_task_variable`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetTaskVariableError {
    Status404(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_task_variable_binary`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetTaskVariableBinaryError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_task_variables`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetTaskVariablesError {
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`modify_task_variables`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum ModifyTaskVariablesError {
    Status400(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`put_task_variable`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum PutTaskVariableError {
    Status400(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`set_binary_task_variable`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SetBinaryTaskVariableError {
    Status400(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Removes a variable that is visible to a task. A variable is visible to a task if it is a local task variable or declared in a parent scope of the task. See documentation on [visiblity of variables](https://docs.operaton.org/docs/documentation/user-guide/process-engine/variables/).
pub async fn delete_task_variable(configuration: &configuration::Configuration, params: DeleteTaskVariableParams) -> Result<(), Error<DeleteTaskVariableError>> {

    let uri_str = format!("{}/task/{id}/variables/{varName}", configuration.base_path, id=crate::apis::path_segment(&params.id)?, varName=crate::apis::path_segment(&params.var_name)?);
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

/// Retrieves a variable from the context of a given task. The variable must be visible from the task. It is visible from the task if it is a local task variable or declared in a parent scope of the task. See documentation on [visiblity of variables](https://docs.operaton.org/docs/documentation/user-guide/process-engine/variables/).
pub async fn get_task_variable(configuration: &configuration::Configuration, params: GetTaskVariableParams) -> Result<models::VariableValueDto, Error<GetTaskVariableError>> {

    let uri_str = format!("{}/task/{id}/variables/{varName}", configuration.base_path, id=crate::apis::path_segment(&params.id)?, varName=crate::apis::path_segment(&params.var_name)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::VariableValueDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::VariableValueDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves a binary variable from the context of a given task. Applicable for byte array and file variables. The variable must be visible from the task. It is visible from the task if it is a local task variable or declared in a parent scope of the task. See documentation on [visiblity of variables](https://docs.operaton.org/docs/documentation/user-guide/process-engine/variables/).
pub async fn get_task_variable_binary(configuration: &configuration::Configuration, params: GetTaskVariableBinaryParams) -> Result<reqwest::Response, Error<GetTaskVariableBinaryError>> {

    let uri_str = format!("{}/task/{id}/variables/{varName}/data", configuration.base_path, id=crate::apis::path_segment(&params.id)?, varName=crate::apis::path_segment(&params.var_name)?);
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

/// Retrieves all variables visible from the task. A variable is visible from the task if it is a local task variable or declared in a parent scope of the task. See documentation on [visiblity of variables](https://docs.operaton.org/docs/documentation/user-guide/process-engine/variables/).
pub async fn get_task_variables(configuration: &configuration::Configuration, params: GetTaskVariablesParams) -> Result<std::collections::HashMap<String, models::VariableValueDto>, Error<GetTaskVariablesError>> {

    let uri_str = format!("{}/task/{id}/variables", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Updates or deletes the variables visible from the task. Updates precede deletions. So, if a variable is updated AND deleted, the deletion overrides the update. A variable is visible from the task if it is a local task variable or declared in a parent scope of the task. See documentation on [visiblity of variables](https://docs.operaton.org/docs/documentation/user-guide/process-engine/variables/).
pub async fn modify_task_variables(configuration: &configuration::Configuration, params: ModifyTaskVariablesParams) -> Result<(), Error<ModifyTaskVariablesError>> {

    let uri_str = format!("{}/task/{id}/variables", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.patch_variables_dto);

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

/// Updates a process variable that is visible from the Task scope. A variable is visible from the task if it is a local task variable, or declared in a parent scope of the task. See the documentation on [variable scopes and visibility](https://docs.operaton.org/docs/documentation/user-guide/process-engine/variables#variable-scopes-and-variable-visibility).  **Note**: If a variable doesn't exist, the variable is created in the top-most scope visible from the task.
pub async fn put_task_variable(configuration: &configuration::Configuration, params: PutTaskVariableParams) -> Result<(), Error<PutTaskVariableError>> {

    let uri_str = format!("{}/task/{id}/variables/{varName}", configuration.base_path, id=crate::apis::path_segment(&params.id)?, varName=crate::apis::path_segment(&params.var_name)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.variable_value_dto);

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

/// Sets the serialized value for a binary variable or the binary value for a file variable visible from the task. A variable is visible from the task if it is a local task variable or declared in a parent scope of the task. See documentation on [visiblity of variables](https://docs.operaton.org/docs/documentation/user-guide/process-engine/variables/).
pub async fn set_binary_task_variable(configuration: &configuration::Configuration, params: SetBinaryTaskVariableParams) -> Result<(), Error<SetBinaryTaskVariableError>> {

    let uri_str = format!("{}/task/{id}/variables/{varName}/data", configuration.base_path, id=crate::apis::path_segment(&params.id)?, varName=crate::apis::path_segment(&params.var_name)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    let mut multipart_form = reqwest::multipart::Form::new();
    if let Some(param_value) = params.data {
        multipart_form = multipart_form.part("data", param_value.into_part()?);
    }
    if let Some(param_value) = params.value_type {
        multipart_form = multipart_form.text("valueType", param_value.to_string());
    }
    req_builder = req_builder.multipart(multipart_form);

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


impl crate::error::ErrorEntity for DeleteTaskVariableError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetTaskVariableError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetTaskVariableBinaryError {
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

impl crate::error::ErrorEntity for GetTaskVariablesError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for ModifyTaskVariablesError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for PutTaskVariableError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SetBinaryTaskVariableError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}
