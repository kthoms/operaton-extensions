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


/// struct for typed errors of method [`get_variable_instance`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetVariableInstanceError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_variable_instance_binary`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetVariableInstanceBinaryError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_variable_instances`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetVariableInstancesError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_variable_instances_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetVariableInstancesCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_variable_instances`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryVariableInstancesError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_variable_instances_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryVariableInstancesCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Retrieves a variable by id.
pub async fn get_variable_instance(configuration: &configuration::Configuration, id: &str, deserialize_value: Option<bool>) -> Result<models::VariableInstanceDto, Error<GetVariableInstanceError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_query_deserialize_value = deserialize_value;

    let uri_str = format!("{}/variable-instance/{id}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::VariableInstanceDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::VariableInstanceDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetVariableInstanceError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the content of a variable by id. Applicable for byte array and file variables.
pub async fn get_variable_instance_binary(configuration: &configuration::Configuration, id: &str) -> Result<reqwest::Response, Error<GetVariableInstanceBinaryError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/variable-instance/{id}/data", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
        let entity: Option<GetVariableInstanceBinaryError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Query for variable instances that fulfill given parameters. Parameters may be the properties of variable instances, such as the name or type. The size of the result set can be retrieved by using the [Get Variable Instance Count](#tag/Variable-Instance/operation/getVariableInstancesCount) method.
pub async fn get_variable_instances(configuration: &configuration::Configuration, variable_name: Option<&str>, variable_name_like: Option<&str>, process_instance_id_in: Option<&str>, execution_id_in: Option<&str>, case_instance_id_in: Option<&str>, case_execution_id_in: Option<&str>, task_id_in: Option<&str>, batch_id_in: Option<&str>, activity_instance_id_in: Option<&str>, tenant_id_in: Option<&str>, variable_values: Option<&str>, variable_names_ignore_case: Option<bool>, variable_values_ignore_case: Option<bool>, variable_scope_id_in: Option<&str>, sort_by: Option<&str>, sort_order: Option<&str>, first_result: Option<i32>, max_results: Option<i32>, deserialize_values: Option<bool>) -> Result<Vec<models::VariableInstanceDto>, Error<GetVariableInstancesError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_variable_name = variable_name;
    let p_query_variable_name_like = variable_name_like;
    let p_query_process_instance_id_in = process_instance_id_in;
    let p_query_execution_id_in = execution_id_in;
    let p_query_case_instance_id_in = case_instance_id_in;
    let p_query_case_execution_id_in = case_execution_id_in;
    let p_query_task_id_in = task_id_in;
    let p_query_batch_id_in = batch_id_in;
    let p_query_activity_instance_id_in = activity_instance_id_in;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_variable_values = variable_values;
    let p_query_variable_names_ignore_case = variable_names_ignore_case;
    let p_query_variable_values_ignore_case = variable_values_ignore_case;
    let p_query_variable_scope_id_in = variable_scope_id_in;
    let p_query_sort_by = sort_by;
    let p_query_sort_order = sort_order;
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;
    let p_query_deserialize_values = deserialize_values;

    let uri_str = format!("{}/variable-instance", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_variable_name {
        req_builder = req_builder.query(&[("variableName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_name_like {
        req_builder = req_builder.query(&[("variableNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id_in {
        req_builder = req_builder.query(&[("processInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_execution_id_in {
        req_builder = req_builder.query(&[("executionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_instance_id_in {
        req_builder = req_builder.query(&[("caseInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_execution_id_in {
        req_builder = req_builder.query(&[("caseExecutionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_id_in {
        req_builder = req_builder.query(&[("taskIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_batch_id_in {
        req_builder = req_builder.query(&[("batchIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_activity_instance_id_in {
        req_builder = req_builder.query(&[("activityInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_values {
        req_builder = req_builder.query(&[("variableValues", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_names_ignore_case {
        req_builder = req_builder.query(&[("variableNamesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_values_ignore_case {
        req_builder = req_builder.query(&[("variableValuesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_scope_id_in {
        req_builder = req_builder.query(&[("variableScopeIdIn", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::VariableInstanceDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::VariableInstanceDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetVariableInstancesError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Query for the number of variable instances that fulfill given parameters. Takes the same parameters as the [Get Variable Instances](#tag/Variable-Instance/operation/getVariableInstances) method.
pub async fn get_variable_instances_count(configuration: &configuration::Configuration, variable_name: Option<&str>, variable_name_like: Option<&str>, process_instance_id_in: Option<&str>, execution_id_in: Option<&str>, case_instance_id_in: Option<&str>, case_execution_id_in: Option<&str>, task_id_in: Option<&str>, batch_id_in: Option<&str>, activity_instance_id_in: Option<&str>, tenant_id_in: Option<&str>, variable_values: Option<&str>, variable_names_ignore_case: Option<bool>, variable_values_ignore_case: Option<bool>, variable_scope_id_in: Option<&str>) -> Result<models::CountResultDto, Error<GetVariableInstancesCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_variable_name = variable_name;
    let p_query_variable_name_like = variable_name_like;
    let p_query_process_instance_id_in = process_instance_id_in;
    let p_query_execution_id_in = execution_id_in;
    let p_query_case_instance_id_in = case_instance_id_in;
    let p_query_case_execution_id_in = case_execution_id_in;
    let p_query_task_id_in = task_id_in;
    let p_query_batch_id_in = batch_id_in;
    let p_query_activity_instance_id_in = activity_instance_id_in;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_variable_values = variable_values;
    let p_query_variable_names_ignore_case = variable_names_ignore_case;
    let p_query_variable_values_ignore_case = variable_values_ignore_case;
    let p_query_variable_scope_id_in = variable_scope_id_in;

    let uri_str = format!("{}/variable-instance/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_variable_name {
        req_builder = req_builder.query(&[("variableName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_name_like {
        req_builder = req_builder.query(&[("variableNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id_in {
        req_builder = req_builder.query(&[("processInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_execution_id_in {
        req_builder = req_builder.query(&[("executionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_instance_id_in {
        req_builder = req_builder.query(&[("caseInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_execution_id_in {
        req_builder = req_builder.query(&[("caseExecutionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_id_in {
        req_builder = req_builder.query(&[("taskIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_batch_id_in {
        req_builder = req_builder.query(&[("batchIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_activity_instance_id_in {
        req_builder = req_builder.query(&[("activityInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_values {
        req_builder = req_builder.query(&[("variableValues", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_names_ignore_case {
        req_builder = req_builder.query(&[("variableNamesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_values_ignore_case {
        req_builder = req_builder.query(&[("variableValuesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_scope_id_in {
        req_builder = req_builder.query(&[("variableScopeIdIn", &param_value.to_string())]);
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
        let entity: Option<GetVariableInstancesCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Query for variable instances that fulfill given parameters through a JSON object. This method is slightly more powerful than the [Get Variable Instances](#tag/Variable-Instance/operation/getVariableInstances) method because it allows filtering by multiple variable instances of types `String`, `Number` or `Boolean`.
pub async fn query_variable_instances(configuration: &configuration::Configuration, first_result: Option<i32>, max_results: Option<i32>, deserialize_values: Option<bool>, variable_instance_query_dto: Option<models::VariableInstanceQueryDto>) -> Result<Vec<models::VariableInstanceDto>, Error<QueryVariableInstancesError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;
    let p_query_deserialize_values = deserialize_values;
    let p_body_variable_instance_query_dto = variable_instance_query_dto;

    let uri_str = format!("{}/variable-instance", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref param_value) = p_query_first_result {
        req_builder = req_builder.query(&[("firstResult", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_max_results {
        req_builder = req_builder.query(&[("maxResults", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_deserialize_values {
        req_builder = req_builder.query(&[("deserializeValues", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_variable_instance_query_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::VariableInstanceDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::VariableInstanceDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<QueryVariableInstancesError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Query for the number of variable instances that fulfill given parameters. This method takes the same message body as the [Get Variable Instances POST](#tag/Variable-Instance/operation/queryVariableInstances) method and therefore it is slightly more powerful than the [Get Variable Instance Count](#tag/Variable-Instance/operation/getVariableInstancesCount) method.
pub async fn query_variable_instances_count(configuration: &configuration::Configuration, variable_instance_query_dto: Option<models::VariableInstanceQueryDto>) -> Result<models::CountResultDto, Error<QueryVariableInstancesCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_body_variable_instance_query_dto = variable_instance_query_dto;

    let uri_str = format!("{}/variable-instance/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_variable_instance_query_dto);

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
        let entity: Option<QueryVariableInstancesCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

