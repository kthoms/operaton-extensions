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


/// struct for typed errors of method [`delete_task_local_variable`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteTaskLocalVariableError {
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_task_local_variable`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetTaskLocalVariableError {
    Status404(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_task_local_variable_binary`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetTaskLocalVariableBinaryError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_task_local_variables`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetTaskLocalVariablesError {
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`modify_task_local_variables`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum ModifyTaskLocalVariablesError {
    Status400(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`put_task_local_variable`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum PutTaskLocalVariableError {
    Status400(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`set_binary_task_local_variable`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SetBinaryTaskLocalVariableError {
    Status400(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Removes a local variable from a task by id.
pub async fn delete_task_local_variable(configuration: &configuration::Configuration, id: &str, var_name: &str) -> Result<(), Error<DeleteTaskLocalVariableError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_path_var_name = var_name;

    let uri_str = format!("{}/task/{id}/localVariables/{varName}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?, varName=crate::apis::path_segment(p_path_var_name)?);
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
        let entity: Option<DeleteTaskLocalVariableError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves a variable from the context of a given task by id.
pub async fn get_task_local_variable(configuration: &configuration::Configuration, id: &str, var_name: &str, deserialize_value: Option<bool>) -> Result<models::VariableValueDto, Error<GetTaskLocalVariableError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_path_var_name = var_name;
    let p_query_deserialize_value = deserialize_value;

    let uri_str = format!("{}/task/{id}/localVariables/{varName}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?, varName=crate::apis::path_segment(p_path_var_name)?);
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
        let entity: Option<GetTaskLocalVariableError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves a binary variable from the context of a given task by id. Applicable for byte array and file variables.
pub async fn get_task_local_variable_binary(configuration: &configuration::Configuration, id: &str, var_name: &str) -> Result<reqwest::Response, Error<GetTaskLocalVariableBinaryError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_path_var_name = var_name;

    let uri_str = format!("{}/task/{id}/localVariables/{varName}/data", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?, varName=crate::apis::path_segment(p_path_var_name)?);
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
        let entity: Option<GetTaskLocalVariableBinaryError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves all variables of a given task by id.
pub async fn get_task_local_variables(configuration: &configuration::Configuration, id: &str, deserialize_values: Option<bool>) -> Result<std::collections::HashMap<String, models::VariableValueDto>, Error<GetTaskLocalVariablesError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_query_deserialize_values = deserialize_values;

    let uri_str = format!("{}/task/{id}/localVariables", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
        let entity: Option<GetTaskLocalVariablesError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Updates or deletes the variables in the context of a task. Updates precede deletions. So, if a variable is updated AND deleted, the deletion overrides the update.
pub async fn modify_task_local_variables(configuration: &configuration::Configuration, id: &str, patch_variables_dto: Option<models::PatchVariablesDto>) -> Result<(), Error<ModifyTaskLocalVariablesError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_patch_variables_dto = patch_variables_dto;

    let uri_str = format!("{}/task/{id}/localVariables", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
        let entity: Option<ModifyTaskLocalVariablesError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Sets a variable in the context of a given task.
pub async fn put_task_local_variable(configuration: &configuration::Configuration, id: &str, var_name: &str, variable_value_dto: Option<models::VariableValueDto>) -> Result<(), Error<PutTaskLocalVariableError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_path_var_name = var_name;
    let p_body_variable_value_dto = variable_value_dto;

    let uri_str = format!("{}/task/{id}/localVariables/{varName}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?, varName=crate::apis::path_segment(p_path_var_name)?);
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
        let entity: Option<PutTaskLocalVariableError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Sets the serialized value for a binary variable or the binary value for a file variable.
pub async fn set_binary_task_local_variable(configuration: &configuration::Configuration, id: &str, var_name: &str, data: Option<crate::upload::Upload>, value_type: Option<&str>) -> Result<(), Error<SetBinaryTaskLocalVariableError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_path_var_name = var_name;
    let p_form_data = data;
    let p_form_value_type = value_type;

    let uri_str = format!("{}/task/{id}/localVariables/{varName}/data", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?, varName=crate::apis::path_segment(p_path_var_name)?);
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
        let entity: Option<SetBinaryTaskLocalVariableError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

