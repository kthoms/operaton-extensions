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

/// struct for passing parameters to the method [`create_incident`]
#[derive(Clone, Debug)]
pub struct CreateIncidentParams {
    /// The id of the execution to create a new incident for.
    pub id: String,
    pub create_incident_dto: Option<models::CreateIncidentDto>
}

impl CreateIncidentParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, create_incident_dto: None }
    }
}

/// struct for passing parameters to the method [`delete_local_execution_variable`]
#[derive(Clone, Debug)]
pub struct DeleteLocalExecutionVariableParams {
    /// The id of the execution to delete the variable from.
    pub id: String,
    /// The name of the variable to delete.
    pub var_name: String
}

impl DeleteLocalExecutionVariableParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String, var_name: String) -> Self {
        Self { id, var_name }
    }
}

/// struct for passing parameters to the method [`get_execution`]
#[derive(Clone, Debug)]
pub struct GetExecutionParams {
    /// The id of the execution to be retrieved.
    pub id: String
}

impl GetExecutionParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_executions`]
#[derive(Clone, Debug, Default)]
pub struct GetExecutionsParams {
    /// Filter by the business key of the process instances the executions belong to.
    pub business_key: Option<String>,
    /// Filter by the process definition the executions run on.
    pub process_definition_id: Option<String>,
    /// Filter by the key of the process definition the executions run on.
    pub process_definition_key: Option<String>,
    /// Filter by the id of the process instance the execution belongs to.
    pub process_instance_id: Option<String>,
    /// Filter by the id of the activity the execution currently executes.
    pub activity_id: Option<String>,
    /// Select only those executions that expect a signal of the given name.
    pub signal_event_subscription_name: Option<String>,
    /// Select only those executions that expect a message of the given name.
    pub message_event_subscription_name: Option<String>,
    /// Only include active executions. Value may only be `true`, as `false` is the default behavior.
    pub active: Option<bool>,
    /// Only include suspended executions. Value may only be `true`, as `false` is the default behavior.
    pub suspended: Option<bool>,
    /// Filter by the incident id.
    pub incident_id: Option<String>,
    /// Filter by the incident type. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/incidents/#incident-types) for a list of incident types.
    pub incident_type: Option<String>,
    /// Filter by the incident message. Exact match.
    pub incident_message: Option<String>,
    /// Filter by the incident message that the parameter is a substring of.
    pub incident_message_like: Option<String>,
    /// Filter by a comma-separated list of tenant ids. An execution must have one of the given tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include executions that have variables with certain values. Variable filtering expressions are comma-separated and are structured as follows:  A valid parameter value has the form `key_operator_value`. `key` is the variable name, `operator` is the comparison operator to be used and `value` the variable value. **Note:** Values are always treated as `String` objects on server side.  Valid operator values are: `eq` - equal to; `neq` - not equal to; `gt` - greater than; `gteq` - greater than or equal to; `lt` - lower than; `lteq` - lower than or equal to; `like`. `key` and `value` may not contain underscore or comma characters.
    pub variables: Option<String>,
    /// Only include executions that belong to a process instance with variables with certain values. Variable filtering expressions are comma-separated and are structured as follows:  A valid parameter value has the form `key_operator_value`. `key` is the variable name, `operator` is the comparison operator to be used and `value` the variable value. **Note:** Values are always treated as `String` objects on server side.  Valid operator values are: `eq` - equal to; `neq` - not equal to. `key` and `value` may not contain underscore or comma characters.
    pub process_variables: Option<String>,
    /// Match all variable names provided in `variables` and `processVariables` case- insensitively. If set to `true` **variableName** and **variablename** are treated as equal.
    pub variable_names_ignore_case: Option<bool>,
    /// Match all variable values provided in `variables` and `processVariables` case- insensitively. If set to `true` **variableValue** and **variablevalue** are treated as equal.
    pub variable_values_ignore_case: Option<bool>,
    /// Sort the results lexicographically by a given criterion. Must be used in conjunction with the sortOrder parameter.
    pub sort_by: Option<String>,
    /// Sort the results in a given order. Values may be asc for ascending order or desc for descending order. Must be used in conjunction with the sortBy parameter.
    pub sort_order: Option<String>,
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>
}

/// struct for passing parameters to the method [`get_executions_count`]
#[derive(Clone, Debug, Default)]
pub struct GetExecutionsCountParams {
    /// Filter by the business key of the process instances the executions belong to.
    pub business_key: Option<String>,
    /// Filter by the process definition the executions run on.
    pub process_definition_id: Option<String>,
    /// Filter by the key of the process definition the executions run on.
    pub process_definition_key: Option<String>,
    /// Filter by the id of the process instance the execution belongs to.
    pub process_instance_id: Option<String>,
    /// Filter by the id of the activity the execution currently executes.
    pub activity_id: Option<String>,
    /// Select only those executions that expect a signal of the given name.
    pub signal_event_subscription_name: Option<String>,
    /// Select only those executions that expect a message of the given name.
    pub message_event_subscription_name: Option<String>,
    /// Only include active executions. Value may only be `true`, as `false` is the default behavior.
    pub active: Option<bool>,
    /// Only include suspended executions. Value may only be `true`, as `false` is the default behavior.
    pub suspended: Option<bool>,
    /// Filter by the incident id.
    pub incident_id: Option<String>,
    /// Filter by the incident type. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/incidents/#incident-types) for a list of incident types.
    pub incident_type: Option<String>,
    /// Filter by the incident message. Exact match.
    pub incident_message: Option<String>,
    /// Filter by the incident message that the parameter is a substring of.
    pub incident_message_like: Option<String>,
    /// Filter by a comma-separated list of tenant ids. An execution must have one of the given tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include executions that have variables with certain values. Variable filtering expressions are comma-separated and are structured as follows:  A valid parameter value has the form `key_operator_value`. `key` is the variable name, `operator` is the comparison operator to be used and `value` the variable value. **Note:** Values are always treated as `String` objects on server side.  Valid operator values are: `eq` - equal to; `neq` - not equal to; `gt` - greater than; `gteq` - greater than or equal to; `lt` - lower than; `lteq` - lower than or equal to; `like`. `key` and `value` may not contain underscore or comma characters.
    pub variables: Option<String>,
    /// Only include executions that belong to a process instance with variables with certain values. Variable filtering expressions are comma-separated and are structured as follows:  A valid parameter value has the form `key_operator_value`. `key` is the variable name, `operator` is the comparison operator to be used and `value` the variable value. **Note:** Values are always treated as `String` objects on server side.  Valid operator values are: `eq` - equal to; `neq` - not equal to. `key` and `value` may not contain underscore or comma characters.
    pub process_variables: Option<String>,
    /// Match all variable names provided in `variables` and `processVariables` case- insensitively. If set to `true` **variableName** and **variablename** are treated as equal.
    pub variable_names_ignore_case: Option<bool>,
    /// Match all variable values provided in `variables` and `processVariables` case- insensitively. If set to `true` **variableValue** and **variablevalue** are treated as equal.
    pub variable_values_ignore_case: Option<bool>
}

/// struct for passing parameters to the method [`get_local_execution_variable`]
#[derive(Clone, Debug)]
pub struct GetLocalExecutionVariableParams {
    /// The id of the execution to retrieve the variable from.
    pub id: String,
    /// The name of the variable to get.
    pub var_name: String,
    /// Determines whether serializable variable values (typically variables that store custom Java objects) should be deserialized on server side (default `true`).  If set to `true`, a serializable variable will be deserialized on server side and transformed to JSON using [Jackson's](https://github.com/FasterXML/jackson) POJO/bean property introspection feature. Note that this requires the Java classes of the variable value to be on the REST API's classpath. If set to `false`, a serializable variable will be returned in its serialized format. For example, a variable that is serialized as XML will be returned as a JSON string containing XML.  **Note:** While `true` is the default value for reasons of backward compatibility, we recommend setting this parameter to `false` when developing web applications that are independent of the Java process applications deployed to the engine.
    pub deserialize_value: Option<bool>
}

impl GetLocalExecutionVariableParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String, var_name: String) -> Self {
        Self { id, var_name, deserialize_value: None }
    }
}

/// struct for passing parameters to the method [`get_local_execution_variable_binary`]
#[derive(Clone, Debug)]
pub struct GetLocalExecutionVariableBinaryParams {
    /// The id of the execution to retrieve the variable from.
    pub id: String,
    /// The name of the variable to get.
    pub var_name: String
}

impl GetLocalExecutionVariableBinaryParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String, var_name: String) -> Self {
        Self { id, var_name }
    }
}

/// struct for passing parameters to the method [`get_local_execution_variables`]
#[derive(Clone, Debug)]
pub struct GetLocalExecutionVariablesParams {
    /// The id of the execution to retrieve the variables from.
    pub id: String,
    /// Determines whether serializable variable values (typically variables that store custom Java objects) should be deserialized on server side (default `true`).  If set to `true`, a serializable variable will be deserialized on server side and transformed to JSON using [Jackson's](https://github.com/FasterXML/jackson) POJO/bean property introspection feature. Note that this requires the Java classes of the variable value to be on the REST API's classpath.  If set to `false`, a serializable variable will be returned in its serialized format. For example, a variable that is serialized as XML will be returned as a JSON string containing XML.  **Note:** While `true` is the default value for reasons of backward compatibility, we recommend setting this parameter to `false` when developing web applications that are independent of the Java process applications deployed to the engine.
    pub deserialize_values: Option<bool>
}

impl GetLocalExecutionVariablesParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, deserialize_values: None }
    }
}

/// struct for passing parameters to the method [`get_message_event_subscription`]
#[derive(Clone, Debug)]
pub struct GetMessageEventSubscriptionParams {
    /// The id of the execution that holds the subscription.
    pub id: String,
    /// The name of the message that the subscription corresponds to.
    pub message_name: String
}

impl GetMessageEventSubscriptionParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String, message_name: String) -> Self {
        Self { id, message_name }
    }
}

/// struct for passing parameters to the method [`modify_local_execution_variables`]
#[derive(Clone, Debug)]
pub struct ModifyLocalExecutionVariablesParams {
    /// The id of the execution to set variables for.
    pub id: String,
    pub patch_variables_dto: Option<models::PatchVariablesDto>
}

impl ModifyLocalExecutionVariablesParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, patch_variables_dto: None }
    }
}

/// struct for passing parameters to the method [`put_local_execution_variable`]
#[derive(Clone, Debug)]
pub struct PutLocalExecutionVariableParams {
    /// The id of the execution to set the variable for.
    pub id: String,
    /// The name of the variable to set.
    pub var_name: String,
    pub variable_value_dto: Option<models::VariableValueDto>
}

impl PutLocalExecutionVariableParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String, var_name: String) -> Self {
        Self { id, var_name, variable_value_dto: None }
    }
}

/// struct for passing parameters to the method [`query_executions`]
#[derive(Clone, Debug, Default)]
pub struct QueryExecutionsParams {
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>,
    pub execution_query_dto: Option<models::ExecutionQueryDto>
}

/// struct for passing parameters to the method [`query_executions_count`]
#[derive(Clone, Debug, Default)]
pub struct QueryExecutionsCountParams {
    pub execution_query_dto: Option<models::ExecutionQueryDto>
}

/// struct for passing parameters to the method [`set_local_execution_variable_binary`]
#[derive(Clone, Debug)]
pub struct SetLocalExecutionVariableBinaryParams {
    /// The id of the execution to set the variable for.
    pub id: String,
    /// The name of the variable to set.
    pub var_name: String,
    /// The binary data to be set. For File variables, this multipart can contain the filename, binary value and MIME type of the file variable to be set Only the filename is mandatory.
    pub data: Option<crate::upload::Upload>,
    /// The name of the variable type. Either Bytes for a byte array variable or File for a file variable.
    pub value_type: Option<String>
}

impl SetLocalExecutionVariableBinaryParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String, var_name: String) -> Self {
        Self { id, var_name, data: None, value_type: None }
    }
}

/// struct for passing parameters to the method [`signal_execution`]
#[derive(Clone, Debug)]
pub struct SignalExecutionParams {
    /// The id of the execution to signal.
    pub id: String,
    pub execution_trigger_dto: Option<models::ExecutionTriggerDto>
}

impl SignalExecutionParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, execution_trigger_dto: None }
    }
}

/// struct for passing parameters to the method [`trigger_event`]
#[derive(Clone, Debug)]
pub struct TriggerEventParams {
    /// The id of the execution to submit the message to.
    pub id: String,
    /// The name of the message that the addressed subscription corresponds to.
    pub message_name: String,
    pub execution_trigger_dto: Option<models::ExecutionTriggerDto>
}

impl TriggerEventParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String, message_name: String) -> Self {
        Self { id, message_name, execution_trigger_dto: None }
    }
}


/// struct for typed errors of method [`create_incident`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum CreateIncidentError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`delete_local_execution_variable`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteLocalExecutionVariableError {
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_execution`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetExecutionError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_executions`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetExecutionsError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_executions_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetExecutionsCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_local_execution_variable`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetLocalExecutionVariableError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_local_execution_variable_binary`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetLocalExecutionVariableBinaryError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_local_execution_variables`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetLocalExecutionVariablesError {
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_message_event_subscription`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetMessageEventSubscriptionError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`modify_local_execution_variables`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum ModifyLocalExecutionVariablesError {
    Status400(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`put_local_execution_variable`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum PutLocalExecutionVariableError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_executions`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryExecutionsError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_executions_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryExecutionsCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`set_local_execution_variable_binary`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SetLocalExecutionVariableBinaryError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`signal_execution`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SignalExecutionError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`trigger_event`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum TriggerEventError {
    Status400(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Creates a custom incident with given properties.
pub async fn create_incident(configuration: &configuration::Configuration, params: CreateIncidentParams) -> Result<models::IncidentDto, Error<CreateIncidentError>> {

    let uri_str = format!("{}/execution/{id}/create-incident", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.create_incident_dto);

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

/// Deletes a variable in the context of a given execution by id. Deletion does not propagate upwards in the execution hierarchy.
pub async fn delete_local_execution_variable(configuration: &configuration::Configuration, params: DeleteLocalExecutionVariableParams) -> Result<(), Error<DeleteLocalExecutionVariableError>> {

    let uri_str = format!("{}/execution/{id}/localVariables/{varName}", configuration.base_path, id=crate::apis::path_segment(&params.id)?, varName=crate::apis::path_segment(&params.var_name)?);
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

/// Retrieves an execution by id, according to the `Execution` interface in the engine.
pub async fn get_execution(configuration: &configuration::Configuration, params: GetExecutionParams) -> Result<models::ExecutionDto, Error<GetExecutionError>> {

    let uri_str = format!("{}/execution/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ExecutionDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ExecutionDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the executions that fulfill given parameters. Parameters may be static as well as dynamic runtime properties of executions. The size of the result set can be retrieved by using the [Get Execution Count](#tag/Execution/operation/getExecutionsCount) method.
pub async fn get_executions(configuration: &configuration::Configuration, params: GetExecutionsParams) -> Result<Vec<models::ExecutionDto>, Error<GetExecutionsError>> {

    let uri_str = format!("{}/execution", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.business_key {
        req_builder = req_builder.query(&[("businessKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_id {
        req_builder = req_builder.query(&[("activityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.signal_event_subscription_name {
        req_builder = req_builder.query(&[("signalEventSubscriptionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.message_event_subscription_name {
        req_builder = req_builder.query(&[("messageEventSubscriptionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.active {
        req_builder = req_builder.query(&[("active", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.suspended {
        req_builder = req_builder.query(&[("suspended", &param_value.to_string())]);
    }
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
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variables {
        req_builder = req_builder.query(&[("variables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_variables {
        req_builder = req_builder.query(&[("processVariables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_names_ignore_case {
        req_builder = req_builder.query(&[("variableNamesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_values_ignore_case {
        req_builder = req_builder.query(&[("variableValuesIgnoreCase", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::ExecutionDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::ExecutionDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of executions that fulfill given parameters. Takes the same parameters as the [Get Executions](#tag/Execution/operation/getExecutions) method.
pub async fn get_executions_count(configuration: &configuration::Configuration, params: GetExecutionsCountParams) -> Result<models::CountResultDto, Error<GetExecutionsCountError>> {

    let uri_str = format!("{}/execution/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.business_key {
        req_builder = req_builder.query(&[("businessKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_id {
        req_builder = req_builder.query(&[("activityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.signal_event_subscription_name {
        req_builder = req_builder.query(&[("signalEventSubscriptionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.message_event_subscription_name {
        req_builder = req_builder.query(&[("messageEventSubscriptionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.active {
        req_builder = req_builder.query(&[("active", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.suspended {
        req_builder = req_builder.query(&[("suspended", &param_value.to_string())]);
    }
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
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variables {
        req_builder = req_builder.query(&[("variables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_variables {
        req_builder = req_builder.query(&[("processVariables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_names_ignore_case {
        req_builder = req_builder.query(&[("variableNamesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_values_ignore_case {
        req_builder = req_builder.query(&[("variableValuesIgnoreCase", &param_value.to_string())]);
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

/// Retrieves a variable from the context of a given execution by id. Does not traverse the parent execution hierarchy.
pub async fn get_local_execution_variable(configuration: &configuration::Configuration, params: GetLocalExecutionVariableParams) -> Result<models::VariableValueDto, Error<GetLocalExecutionVariableError>> {

    let uri_str = format!("{}/execution/{id}/localVariables/{varName}", configuration.base_path, id=crate::apis::path_segment(&params.id)?, varName=crate::apis::path_segment(&params.var_name)?);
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

/// Retrieves a binary variable from the context of a given execution by id. Does not traverse the parent execution hierarchy. Applicable for byte array and file variables.
pub async fn get_local_execution_variable_binary(configuration: &configuration::Configuration, params: GetLocalExecutionVariableBinaryParams) -> Result<reqwest::Response, Error<GetLocalExecutionVariableBinaryError>> {

    let uri_str = format!("{}/execution/{id}/localVariables/{varName}/data", configuration.base_path, id=crate::apis::path_segment(&params.id)?, varName=crate::apis::path_segment(&params.var_name)?);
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

/// Retrieves all variables of a given execution by id.
pub async fn get_local_execution_variables(configuration: &configuration::Configuration, params: GetLocalExecutionVariablesParams) -> Result<std::collections::HashMap<String, models::VariableValueDto>, Error<GetLocalExecutionVariablesError>> {

    let uri_str = format!("{}/execution/{id}/localVariables", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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

/// Retrieves a message event subscription for a given execution by id and a message name.
pub async fn get_message_event_subscription(configuration: &configuration::Configuration, params: GetMessageEventSubscriptionParams) -> Result<models::EventSubscriptionDto, Error<GetMessageEventSubscriptionError>> {

    let uri_str = format!("{}/execution/{id}/messageSubscriptions/{messageName}", configuration.base_path, id=crate::apis::path_segment(&params.id)?, messageName=crate::apis::path_segment(&params.message_name)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::EventSubscriptionDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::EventSubscriptionDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Updates or deletes the variables in the context of an execution by id. The updates do not propagate upwards in the execution hierarchy. Updates precede deletions. So, if a variable is updated AND deleted, the deletion overrides the update.
pub async fn modify_local_execution_variables(configuration: &configuration::Configuration, params: ModifyLocalExecutionVariablesParams) -> Result<(), Error<ModifyLocalExecutionVariablesError>> {

    let uri_str = format!("{}/execution/{id}/localVariables", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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

/// Sets a variable in the context of a given execution by id. Update does not propagate upwards in the execution hierarchy.
pub async fn put_local_execution_variable(configuration: &configuration::Configuration, params: PutLocalExecutionVariableParams) -> Result<(), Error<PutLocalExecutionVariableError>> {

    let uri_str = format!("{}/execution/{id}/localVariables/{varName}", configuration.base_path, id=crate::apis::path_segment(&params.id)?, varName=crate::apis::path_segment(&params.var_name)?);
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

/// Queries for executions that fulfill given parameters through a JSON object. This method is slightly more powerful than the [Get Executions](#tag/Execution/operation/getExecutions) method because it allows to filter by multiple instance and execution variables of types `String`, `Number` or `Boolean`.
pub async fn query_executions(configuration: &configuration::Configuration, params: QueryExecutionsParams) -> Result<Vec<models::ExecutionDto>, Error<QueryExecutionsError>> {

    let uri_str = format!("{}/execution", configuration.base_path);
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
    req_builder = req_builder.json(&params.execution_query_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::ExecutionDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::ExecutionDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of executions that fulfill given parameters. This method takes the same message body as the [Get Executions POST](#tag/Execution/operation/queryExecutions) method and therefore it is slightly more powerful than the [Get Execution Count](#tag/Execution/operation/getExecutionsCount) method.
pub async fn query_executions_count(configuration: &configuration::Configuration, params: QueryExecutionsCountParams) -> Result<models::CountResultDto, Error<QueryExecutionsCountError>> {

    let uri_str = format!("{}/execution/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.execution_query_dto);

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

/// Sets the serialized value for a binary variable or the binary value for a file variable in the context of a given execution by id.
pub async fn set_local_execution_variable_binary(configuration: &configuration::Configuration, params: SetLocalExecutionVariableBinaryParams) -> Result<(), Error<SetLocalExecutionVariableBinaryError>> {

    let uri_str = format!("{}/execution/{id}/localVariables/{varName}/data", configuration.base_path, id=crate::apis::path_segment(&params.id)?, varName=crate::apis::path_segment(&params.var_name)?);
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

/// Signals an execution by id. Can for example be used to explicitly skip user tasks or signal asynchronous continuations.
pub async fn signal_execution(configuration: &configuration::Configuration, params: SignalExecutionParams) -> Result<(), Error<SignalExecutionError>> {

    let uri_str = format!("{}/execution/{id}/signal", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.execution_trigger_dto);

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

/// Delivers a message to a specific execution by id, to trigger an existing message event subscription. Inject process variables as the message's payload.
pub async fn trigger_event(configuration: &configuration::Configuration, params: TriggerEventParams) -> Result<(), Error<TriggerEventError>> {

    let uri_str = format!("{}/execution/{id}/messageSubscriptions/{messageName}/trigger", configuration.base_path, id=crate::apis::path_segment(&params.id)?, messageName=crate::apis::path_segment(&params.message_name)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.execution_trigger_dto);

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


impl crate::error::ErrorEntity for CreateIncidentError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for DeleteLocalExecutionVariableError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetExecutionError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetExecutionsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetExecutionsCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetLocalExecutionVariableError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetLocalExecutionVariableBinaryError {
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

impl crate::error::ErrorEntity for GetLocalExecutionVariablesError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetMessageEventSubscriptionError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for ModifyLocalExecutionVariablesError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for PutLocalExecutionVariableError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryExecutionsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryExecutionsCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SetLocalExecutionVariableBinaryError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SignalExecutionError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for TriggerEventError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}
