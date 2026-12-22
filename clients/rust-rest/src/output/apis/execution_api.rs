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
pub async fn create_incident(configuration: &configuration::Configuration, id: &str, create_incident_dto: Option<models::CreateIncidentDto>) -> Result<models::IncidentDto, Error<CreateIncidentError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_create_incident_dto = create_incident_dto;

    let uri_str = format!("{}/execution/{id}/create-incident", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_create_incident_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::IncidentDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::IncidentDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<CreateIncidentError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Deletes a variable in the context of a given execution by id. Deletion does not propagate upwards in the execution hierarchy.
pub async fn delete_local_execution_variable(configuration: &configuration::Configuration, id: &str, var_name: &str) -> Result<(), Error<DeleteLocalExecutionVariableError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_path_var_name = var_name;

    let uri_str = format!("{}/execution/{id}/localVariables/{varName}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?, varName=crate::apis::path_segment(p_path_var_name)?);
    let mut req_builder = configuration.client.request(reqwest::Method::DELETE, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<DeleteLocalExecutionVariableError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves an execution by id, according to the `Execution` interface in the engine.
pub async fn get_execution(configuration: &configuration::Configuration, id: &str) -> Result<models::ExecutionDto, Error<GetExecutionError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/execution/{id}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ExecutionDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ExecutionDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetExecutionError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for the executions that fulfill given parameters. Parameters may be static as well as dynamic runtime properties of executions. The size of the result set can be retrieved by using the [Get Execution Count](#tag/Execution/operation/getExecutionsCount) method.
pub async fn get_executions(configuration: &configuration::Configuration, business_key: Option<&str>, process_definition_id: Option<&str>, process_definition_key: Option<&str>, process_instance_id: Option<&str>, activity_id: Option<&str>, signal_event_subscription_name: Option<&str>, message_event_subscription_name: Option<&str>, active: Option<bool>, suspended: Option<bool>, incident_id: Option<&str>, incident_type: Option<&str>, incident_message: Option<&str>, incident_message_like: Option<&str>, tenant_id_in: Option<&str>, variables: Option<&str>, process_variables: Option<&str>, variable_names_ignore_case: Option<bool>, variable_values_ignore_case: Option<bool>, sort_by: Option<&str>, sort_order: Option<&str>, first_result: Option<i32>, max_results: Option<i32>) -> Result<Vec<models::ExecutionDto>, Error<GetExecutionsError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_business_key = business_key;
    let p_query_process_definition_id = process_definition_id;
    let p_query_process_definition_key = process_definition_key;
    let p_query_process_instance_id = process_instance_id;
    let p_query_activity_id = activity_id;
    let p_query_signal_event_subscription_name = signal_event_subscription_name;
    let p_query_message_event_subscription_name = message_event_subscription_name;
    let p_query_active = active;
    let p_query_suspended = suspended;
    let p_query_incident_id = incident_id;
    let p_query_incident_type = incident_type;
    let p_query_incident_message = incident_message;
    let p_query_incident_message_like = incident_message_like;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_variables = variables;
    let p_query_process_variables = process_variables;
    let p_query_variable_names_ignore_case = variable_names_ignore_case;
    let p_query_variable_values_ignore_case = variable_values_ignore_case;
    let p_query_sort_by = sort_by;
    let p_query_sort_order = sort_order;
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;

    let uri_str = format!("{}/execution", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_business_key {
        req_builder = req_builder.query(&[("businessKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_activity_id {
        req_builder = req_builder.query(&[("activityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_signal_event_subscription_name {
        req_builder = req_builder.query(&[("signalEventSubscriptionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_message_event_subscription_name {
        req_builder = req_builder.query(&[("messageEventSubscriptionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_active {
        req_builder = req_builder.query(&[("active", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_suspended {
        req_builder = req_builder.query(&[("suspended", &param_value.to_string())]);
    }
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
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variables {
        req_builder = req_builder.query(&[("variables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_variables {
        req_builder = req_builder.query(&[("processVariables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_names_ignore_case {
        req_builder = req_builder.query(&[("variableNamesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_values_ignore_case {
        req_builder = req_builder.query(&[("variableValuesIgnoreCase", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::ExecutionDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::ExecutionDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetExecutionsError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for the number of executions that fulfill given parameters. Takes the same parameters as the [Get Executions](#tag/Execution/operation/getExecutions) method.
pub async fn get_executions_count(configuration: &configuration::Configuration, business_key: Option<&str>, process_definition_id: Option<&str>, process_definition_key: Option<&str>, process_instance_id: Option<&str>, activity_id: Option<&str>, signal_event_subscription_name: Option<&str>, message_event_subscription_name: Option<&str>, active: Option<bool>, suspended: Option<bool>, incident_id: Option<&str>, incident_type: Option<&str>, incident_message: Option<&str>, incident_message_like: Option<&str>, tenant_id_in: Option<&str>, variables: Option<&str>, process_variables: Option<&str>, variable_names_ignore_case: Option<bool>, variable_values_ignore_case: Option<bool>) -> Result<models::CountResultDto, Error<GetExecutionsCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_business_key = business_key;
    let p_query_process_definition_id = process_definition_id;
    let p_query_process_definition_key = process_definition_key;
    let p_query_process_instance_id = process_instance_id;
    let p_query_activity_id = activity_id;
    let p_query_signal_event_subscription_name = signal_event_subscription_name;
    let p_query_message_event_subscription_name = message_event_subscription_name;
    let p_query_active = active;
    let p_query_suspended = suspended;
    let p_query_incident_id = incident_id;
    let p_query_incident_type = incident_type;
    let p_query_incident_message = incident_message;
    let p_query_incident_message_like = incident_message_like;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_variables = variables;
    let p_query_process_variables = process_variables;
    let p_query_variable_names_ignore_case = variable_names_ignore_case;
    let p_query_variable_values_ignore_case = variable_values_ignore_case;

    let uri_str = format!("{}/execution/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_business_key {
        req_builder = req_builder.query(&[("businessKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_activity_id {
        req_builder = req_builder.query(&[("activityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_signal_event_subscription_name {
        req_builder = req_builder.query(&[("signalEventSubscriptionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_message_event_subscription_name {
        req_builder = req_builder.query(&[("messageEventSubscriptionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_active {
        req_builder = req_builder.query(&[("active", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_suspended {
        req_builder = req_builder.query(&[("suspended", &param_value.to_string())]);
    }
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
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variables {
        req_builder = req_builder.query(&[("variables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_variables {
        req_builder = req_builder.query(&[("processVariables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_names_ignore_case {
        req_builder = req_builder.query(&[("variableNamesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_values_ignore_case {
        req_builder = req_builder.query(&[("variableValuesIgnoreCase", &param_value.to_string())]);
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
        let entity: Option<GetExecutionsCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves a variable from the context of a given execution by id. Does not traverse the parent execution hierarchy.
pub async fn get_local_execution_variable(configuration: &configuration::Configuration, id: &str, var_name: &str, deserialize_value: Option<bool>) -> Result<models::VariableValueDto, Error<GetLocalExecutionVariableError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_path_var_name = var_name;
    let p_query_deserialize_value = deserialize_value;

    let uri_str = format!("{}/execution/{id}/localVariables/{varName}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?, varName=crate::apis::path_segment(p_path_var_name)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_deserialize_value {
        req_builder = req_builder.query(&[("deserializeValue", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::VariableValueDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::VariableValueDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetLocalExecutionVariableError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves a binary variable from the context of a given execution by id. Does not traverse the parent execution hierarchy. Applicable for byte array and file variables.
pub async fn get_local_execution_variable_binary(configuration: &configuration::Configuration, id: &str, var_name: &str) -> Result<reqwest::Response, Error<GetLocalExecutionVariableBinaryError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_path_var_name = var_name;

    let uri_str = format!("{}/execution/{id}/localVariables/{varName}/data", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?, varName=crate::apis::path_segment(p_path_var_name)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        Ok(resp)
    } else {
        let content = resp.text().await?;
        let entity: Option<GetLocalExecutionVariableBinaryError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves all variables of a given execution by id.
pub async fn get_local_execution_variables(configuration: &configuration::Configuration, id: &str, deserialize_values: Option<bool>) -> Result<std::collections::HashMap<String, models::VariableValueDto>, Error<GetLocalExecutionVariablesError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_query_deserialize_values = deserialize_values;

    let uri_str = format!("{}/execution/{id}/localVariables", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_deserialize_values {
        req_builder = req_builder.query(&[("deserializeValues", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetLocalExecutionVariablesError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves a message event subscription for a given execution by id and a message name.
pub async fn get_message_event_subscription(configuration: &configuration::Configuration, id: &str, message_name: &str) -> Result<models::EventSubscriptionDto, Error<GetMessageEventSubscriptionError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_path_message_name = message_name;

    let uri_str = format!("{}/execution/{id}/messageSubscriptions/{messageName}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?, messageName=crate::apis::path_segment(p_path_message_name)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::EventSubscriptionDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::EventSubscriptionDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetMessageEventSubscriptionError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Updates or deletes the variables in the context of an execution by id. The updates do not propagate upwards in the execution hierarchy. Updates precede deletions. So, if a variable is updated AND deleted, the deletion overrides the update.
pub async fn modify_local_execution_variables(configuration: &configuration::Configuration, id: &str, patch_variables_dto: Option<models::PatchVariablesDto>) -> Result<(), Error<ModifyLocalExecutionVariablesError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_patch_variables_dto = patch_variables_dto;

    let uri_str = format!("{}/execution/{id}/localVariables", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_patch_variables_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<ModifyLocalExecutionVariablesError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Sets a variable in the context of a given execution by id. Update does not propagate upwards in the execution hierarchy.
pub async fn put_local_execution_variable(configuration: &configuration::Configuration, id: &str, var_name: &str, variable_value_dto: Option<models::VariableValueDto>) -> Result<(), Error<PutLocalExecutionVariableError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_path_var_name = var_name;
    let p_body_variable_value_dto = variable_value_dto;

    let uri_str = format!("{}/execution/{id}/localVariables/{varName}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?, varName=crate::apis::path_segment(p_path_var_name)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_variable_value_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<PutLocalExecutionVariableError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for executions that fulfill given parameters through a JSON object. This method is slightly more powerful than the [Get Executions](#tag/Execution/operation/getExecutions) method because it allows to filter by multiple instance and execution variables of types `String`, `Number` or `Boolean`.
pub async fn query_executions(configuration: &configuration::Configuration, first_result: Option<i32>, max_results: Option<i32>, execution_query_dto: Option<models::ExecutionQueryDto>) -> Result<Vec<models::ExecutionDto>, Error<QueryExecutionsError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;
    let p_body_execution_query_dto = execution_query_dto;

    let uri_str = format!("{}/execution", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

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
    req_builder = req_builder.json(&p_body_execution_query_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::ExecutionDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::ExecutionDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<QueryExecutionsError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for the number of executions that fulfill given parameters. This method takes the same message body as the [Get Executions POST](#tag/Execution/operation/queryExecutions) method and therefore it is slightly more powerful than the [Get Execution Count](#tag/Execution/operation/getExecutionsCount) method.
pub async fn query_executions_count(configuration: &configuration::Configuration, execution_query_dto: Option<models::ExecutionQueryDto>) -> Result<models::CountResultDto, Error<QueryExecutionsCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_body_execution_query_dto = execution_query_dto;

    let uri_str = format!("{}/execution/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_execution_query_dto);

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
        let entity: Option<QueryExecutionsCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Sets the serialized value for a binary variable or the binary value for a file variable in the context of a given execution by id.
pub async fn set_local_execution_variable_binary(configuration: &configuration::Configuration, id: &str, var_name: &str, data: Option<crate::upload::Upload>, value_type: Option<&str>) -> Result<(), Error<SetLocalExecutionVariableBinaryError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_path_var_name = var_name;
    let p_form_data = data;
    let p_form_value_type = value_type;

    let uri_str = format!("{}/execution/{id}/localVariables/{varName}/data", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?, varName=crate::apis::path_segment(p_path_var_name)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    let mut multipart_form = reqwest::multipart::Form::new();
    if let Some(param_value) = p_form_data {
        multipart_form = multipart_form.part("data", param_value.into_part()?);
    }
    if let Some(param_value) = p_form_value_type {
        multipart_form = multipart_form.text("valueType", param_value.to_string());
    }
    req_builder = req_builder.multipart(multipart_form);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<SetLocalExecutionVariableBinaryError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Signals an execution by id. Can for example be used to explicitly skip user tasks or signal asynchronous continuations.
pub async fn signal_execution(configuration: &configuration::Configuration, id: &str, execution_trigger_dto: Option<models::ExecutionTriggerDto>) -> Result<(), Error<SignalExecutionError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_execution_trigger_dto = execution_trigger_dto;

    let uri_str = format!("{}/execution/{id}/signal", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_execution_trigger_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<SignalExecutionError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Delivers a message to a specific execution by id, to trigger an existing message event subscription. Inject process variables as the message's payload.
pub async fn trigger_event(configuration: &configuration::Configuration, id: &str, message_name: &str, execution_trigger_dto: Option<models::ExecutionTriggerDto>) -> Result<(), Error<TriggerEventError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_path_message_name = message_name;
    let p_body_execution_trigger_dto = execution_trigger_dto;

    let uri_str = format!("{}/execution/{id}/messageSubscriptions/{messageName}/trigger", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?, messageName=crate::apis::path_segment(p_path_message_name)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_execution_trigger_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<TriggerEventError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

