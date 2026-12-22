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


/// struct for typed errors of method [`evaluate_decision_by_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum EvaluateDecisionByIdError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`evaluate_decision_by_key`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum EvaluateDecisionByKeyError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`evaluate_decision_by_key_and_tenant`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum EvaluateDecisionByKeyAndTenantError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_decision_definition_by_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDecisionDefinitionByIdError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_decision_definition_by_key`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDecisionDefinitionByKeyError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_decision_definition_by_key_and_tenant_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDecisionDefinitionByKeyAndTenantIdError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_decision_definition_diagram`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDecisionDefinitionDiagramError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_decision_definition_diagram_by_key`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDecisionDefinitionDiagramByKeyError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_decision_definition_diagram_by_key_and_tenant`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDecisionDefinitionDiagramByKeyAndTenantError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_decision_definition_dmn_xml_by_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDecisionDefinitionDmnXmlByIdError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_decision_definition_dmn_xml_by_key`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDecisionDefinitionDmnXmlByKeyError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_decision_definition_dmn_xml_by_key_and_tenant`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDecisionDefinitionDmnXmlByKeyAndTenantError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_decision_definitions`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDecisionDefinitionsError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_decision_definitions_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDecisionDefinitionsCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`update_history_time_to_live_by_decision_definition_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum UpdateHistoryTimeToLiveByDecisionDefinitionIdError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`update_history_time_to_live_by_decision_definition_key`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum UpdateHistoryTimeToLiveByDecisionDefinitionKeyError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`update_history_time_to_live_by_decision_definition_key_and_tenant`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum UpdateHistoryTimeToLiveByDecisionDefinitionKeyAndTenantError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Evaluates a given decision and returns the result. The input values of the decision have to be supplied in the request body.
pub async fn evaluate_decision_by_id(configuration: &configuration::Configuration, id: &str, evaluate_decision_dto: Option<models::EvaluateDecisionDto>) -> Result<Vec<std::collections::HashMap<String, models::VariableValueDto>>, Error<EvaluateDecisionByIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_evaluate_decision_dto = evaluate_decision_dto;

    let uri_str = format!("{}/decision-definition/{id}/evaluate", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_evaluate_decision_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;std::collections::HashMap&lt;String, models::VariableValueDto&gt;&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;std::collections::HashMap&lt;String, models::VariableValueDto&gt;&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<EvaluateDecisionByIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Evaluates the latest version of the decision definition which belongs to no tenant. The input values of the decision have to be supplied in the request body.
pub async fn evaluate_decision_by_key(configuration: &configuration::Configuration, key: &str, evaluate_decision_dto: Option<models::EvaluateDecisionDto>) -> Result<Vec<std::collections::HashMap<String, models::VariableValueDto>>, Error<EvaluateDecisionByKeyError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_body_evaluate_decision_dto = evaluate_decision_dto;

    let uri_str = format!("{}/decision-definition/key/{key}/evaluate", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_evaluate_decision_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;std::collections::HashMap&lt;String, models::VariableValueDto&gt;&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;std::collections::HashMap&lt;String, models::VariableValueDto&gt;&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<EvaluateDecisionByKeyError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Evaluates the latest version of the decision definition for tenant. The input values of the decision have to be supplied in the request body.
pub async fn evaluate_decision_by_key_and_tenant(configuration: &configuration::Configuration, key: &str, tenant_id: &str, evaluate_decision_dto: Option<models::EvaluateDecisionDto>) -> Result<Vec<std::collections::HashMap<String, models::VariableValueDto>>, Error<EvaluateDecisionByKeyAndTenantError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_path_tenant_id = tenant_id;
    let p_body_evaluate_decision_dto = evaluate_decision_dto;

    let uri_str = format!("{}/decision-definition/key/{key}/tenant-id/{tenant_id}/evaluate", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?, tenant_id=crate::apis::path_segment(p_path_tenant_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_evaluate_decision_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;std::collections::HashMap&lt;String, models::VariableValueDto&gt;&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;std::collections::HashMap&lt;String, models::VariableValueDto&gt;&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<EvaluateDecisionByKeyAndTenantError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves a decision definition by id, according to the `DecisionDefinition` interface in the engine.
pub async fn get_decision_definition_by_id(configuration: &configuration::Configuration, id: &str) -> Result<models::DecisionDefinitionDto, Error<GetDecisionDefinitionByIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/decision-definition/{id}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::DecisionDefinitionDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::DecisionDefinitionDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetDecisionDefinitionByIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the latest version of the decision definition which belongs to no tenant.
pub async fn get_decision_definition_by_key(configuration: &configuration::Configuration, key: &str) -> Result<models::DecisionDefinitionDto, Error<GetDecisionDefinitionByKeyError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;

    let uri_str = format!("{}/decision-definition/key/{key}", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::DecisionDefinitionDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::DecisionDefinitionDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetDecisionDefinitionByKeyError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the latest version of the decision definition for tenant
pub async fn get_decision_definition_by_key_and_tenant_id(configuration: &configuration::Configuration, key: &str, tenant_id: &str) -> Result<models::DecisionDefinitionDto, Error<GetDecisionDefinitionByKeyAndTenantIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_path_tenant_id = tenant_id;

    let uri_str = format!("{}/decision-definition/key/{key}/tenant-id/{tenant_id}", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?, tenant_id=crate::apis::path_segment(p_path_tenant_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::DecisionDefinitionDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::DecisionDefinitionDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetDecisionDefinitionByKeyAndTenantIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the diagram of a decision definition.
pub async fn get_decision_definition_diagram(configuration: &configuration::Configuration, id: &str) -> Result<reqwest::Response, Error<GetDecisionDefinitionDiagramError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/decision-definition/{id}/diagram", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
        let entity: Option<GetDecisionDefinitionDiagramError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Returns the diagram for the latest version of the decision definition which belongs to no tenant
pub async fn get_decision_definition_diagram_by_key(configuration: &configuration::Configuration, key: &str) -> Result<reqwest::Response, Error<GetDecisionDefinitionDiagramByKeyError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;

    let uri_str = format!("{}/decision-definition/key/{key}/diagram", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?);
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
        let entity: Option<GetDecisionDefinitionDiagramByKeyError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Returns the XML of the latest version of the decision definition for tenant.
pub async fn get_decision_definition_diagram_by_key_and_tenant(configuration: &configuration::Configuration, key: &str, tenant_id: &str) -> Result<reqwest::Response, Error<GetDecisionDefinitionDiagramByKeyAndTenantError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_path_tenant_id = tenant_id;

    let uri_str = format!("{}/decision-definition/key/{key}/tenant-id/{tenant_id}/diagram", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?, tenant_id=crate::apis::path_segment(p_path_tenant_id)?);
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
        let entity: Option<GetDecisionDefinitionDiagramByKeyAndTenantError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the DMN XML of a decision definition.
pub async fn get_decision_definition_dmn_xml_by_id(configuration: &configuration::Configuration, id: &str) -> Result<models::DecisionDefinitionDiagramDto, Error<GetDecisionDefinitionDmnXmlByIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/decision-definition/{id}/xml", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::DecisionDefinitionDiagramDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::DecisionDefinitionDiagramDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetDecisionDefinitionDmnXmlByIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the XML for the latest version of the decision definition which belongs to no tenant.
pub async fn get_decision_definition_dmn_xml_by_key(configuration: &configuration::Configuration, key: &str) -> Result<models::DecisionDefinitionDiagramDto, Error<GetDecisionDefinitionDmnXmlByKeyError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;

    let uri_str = format!("{}/decision-definition/key/{key}/xml", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::DecisionDefinitionDiagramDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::DecisionDefinitionDiagramDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetDecisionDefinitionDmnXmlByKeyError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the XML of the latest version of the decision definition for tenant
pub async fn get_decision_definition_dmn_xml_by_key_and_tenant(configuration: &configuration::Configuration, key: &str, tenant_id: &str) -> Result<models::DecisionDefinitionDiagramDto, Error<GetDecisionDefinitionDmnXmlByKeyAndTenantError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_path_tenant_id = tenant_id;

    let uri_str = format!("{}/decision-definition/key/{key}/tenant-id/{tenant_id}/xml", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?, tenant_id=crate::apis::path_segment(p_path_tenant_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::DecisionDefinitionDiagramDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::DecisionDefinitionDiagramDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetDecisionDefinitionDmnXmlByKeyAndTenantError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for decision definitions that fulfill given parameters. Parameters may be the properties of decision definitions, such as the name, key or version. The size of the result set can be retrieved by using the [Get Decision Definition Count](#tag/Decision-Definition/operation/getDecisionDefinitionsCount) method.
pub async fn get_decision_definitions(configuration: &configuration::Configuration, sort_by: Option<&str>, sort_order: Option<&str>, first_result: Option<i32>, max_results: Option<i32>, decision_definition_id: Option<&str>, decision_definition_id_in: Option<&str>, name: Option<&str>, name_like: Option<&str>, deployment_id: Option<&str>, deployed_after: Option<chrono::DateTime<chrono::FixedOffset>>, deployed_at: Option<chrono::DateTime<chrono::FixedOffset>>, key: Option<&str>, key_like: Option<&str>, category: Option<&str>, category_like: Option<&str>, version: Option<i32>, latest_version: Option<bool>, resource_name: Option<&str>, resource_name_like: Option<&str>, decision_requirements_definition_id: Option<&str>, decision_requirements_definition_key: Option<&str>, without_decision_requirements_definition: Option<bool>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, include_decision_definitions_without_tenant_id: Option<bool>, version_tag: Option<&str>, version_tag_like: Option<&str>) -> Result<Vec<models::DecisionDefinitionDto>, Error<GetDecisionDefinitionsError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_sort_by = sort_by;
    let p_query_sort_order = sort_order;
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;
    let p_query_decision_definition_id = decision_definition_id;
    let p_query_decision_definition_id_in = decision_definition_id_in;
    let p_query_name = name;
    let p_query_name_like = name_like;
    let p_query_deployment_id = deployment_id;
    let p_query_deployed_after = deployed_after;
    let p_query_deployed_at = deployed_at;
    let p_query_key = key;
    let p_query_key_like = key_like;
    let p_query_category = category;
    let p_query_category_like = category_like;
    let p_query_version = version;
    let p_query_latest_version = latest_version;
    let p_query_resource_name = resource_name;
    let p_query_resource_name_like = resource_name_like;
    let p_query_decision_requirements_definition_id = decision_requirements_definition_id;
    let p_query_decision_requirements_definition_key = decision_requirements_definition_key;
    let p_query_without_decision_requirements_definition = without_decision_requirements_definition;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_include_decision_definitions_without_tenant_id = include_decision_definitions_without_tenant_id;
    let p_query_version_tag = version_tag;
    let p_query_version_tag_like = version_tag_like;

    let uri_str = format!("{}/decision-definition", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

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
    if let Some(ref param_value) = p_query_decision_definition_id {
        req_builder = req_builder.query(&[("decisionDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_definition_id_in {
        req_builder = req_builder.query(&[("decisionDefinitionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_name {
        req_builder = req_builder.query(&[("name", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_name_like {
        req_builder = req_builder.query(&[("nameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_deployment_id {
        req_builder = req_builder.query(&[("deploymentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_deployed_after {
        req_builder = req_builder.query(&[("deployedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_deployed_at {
        req_builder = req_builder.query(&[("deployedAt", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_key {
        req_builder = req_builder.query(&[("key", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_key_like {
        req_builder = req_builder.query(&[("keyLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_category {
        req_builder = req_builder.query(&[("category", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_category_like {
        req_builder = req_builder.query(&[("categoryLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_version {
        req_builder = req_builder.query(&[("version", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_latest_version {
        req_builder = req_builder.query(&[("latestVersion", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_resource_name {
        req_builder = req_builder.query(&[("resourceName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_resource_name_like {
        req_builder = req_builder.query(&[("resourceNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_requirements_definition_id {
        req_builder = req_builder.query(&[("decisionRequirementsDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_requirements_definition_key {
        req_builder = req_builder.query(&[("decisionRequirementsDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_decision_requirements_definition {
        req_builder = req_builder.query(&[("withoutDecisionRequirementsDefinition", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_include_decision_definitions_without_tenant_id {
        req_builder = req_builder.query(&[("includeDecisionDefinitionsWithoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_version_tag {
        req_builder = req_builder.query(&[("versionTag", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_version_tag_like {
        req_builder = req_builder.query(&[("versionTagLike", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::DecisionDefinitionDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::DecisionDefinitionDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetDecisionDefinitionsError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Requests the number of decision definitions that fulfill the query criteria. Takes the same filtering parameters as the [Get Decision Definition](#tag/Decision-Definition/operation/getDecisionDefinitions) method.
pub async fn get_decision_definitions_count(configuration: &configuration::Configuration, decision_definition_id: Option<&str>, decision_definition_id_in: Option<&str>, name: Option<&str>, name_like: Option<&str>, deployment_id: Option<&str>, deployed_after: Option<chrono::DateTime<chrono::FixedOffset>>, deployed_at: Option<chrono::DateTime<chrono::FixedOffset>>, key: Option<&str>, key_like: Option<&str>, category: Option<&str>, category_like: Option<&str>, version: Option<i32>, latest_version: Option<bool>, resource_name: Option<&str>, resource_name_like: Option<&str>, decision_requirements_definition_id: Option<&str>, decision_requirements_definition_key: Option<&str>, without_decision_requirements_definition: Option<bool>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, include_decision_definitions_without_tenant_id: Option<bool>, version_tag: Option<&str>, version_tag_like: Option<&str>) -> Result<models::CountResultDto, Error<GetDecisionDefinitionsCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_decision_definition_id = decision_definition_id;
    let p_query_decision_definition_id_in = decision_definition_id_in;
    let p_query_name = name;
    let p_query_name_like = name_like;
    let p_query_deployment_id = deployment_id;
    let p_query_deployed_after = deployed_after;
    let p_query_deployed_at = deployed_at;
    let p_query_key = key;
    let p_query_key_like = key_like;
    let p_query_category = category;
    let p_query_category_like = category_like;
    let p_query_version = version;
    let p_query_latest_version = latest_version;
    let p_query_resource_name = resource_name;
    let p_query_resource_name_like = resource_name_like;
    let p_query_decision_requirements_definition_id = decision_requirements_definition_id;
    let p_query_decision_requirements_definition_key = decision_requirements_definition_key;
    let p_query_without_decision_requirements_definition = without_decision_requirements_definition;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_include_decision_definitions_without_tenant_id = include_decision_definitions_without_tenant_id;
    let p_query_version_tag = version_tag;
    let p_query_version_tag_like = version_tag_like;

    let uri_str = format!("{}/decision-definition/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_decision_definition_id {
        req_builder = req_builder.query(&[("decisionDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_definition_id_in {
        req_builder = req_builder.query(&[("decisionDefinitionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_name {
        req_builder = req_builder.query(&[("name", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_name_like {
        req_builder = req_builder.query(&[("nameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_deployment_id {
        req_builder = req_builder.query(&[("deploymentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_deployed_after {
        req_builder = req_builder.query(&[("deployedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_deployed_at {
        req_builder = req_builder.query(&[("deployedAt", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_key {
        req_builder = req_builder.query(&[("key", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_key_like {
        req_builder = req_builder.query(&[("keyLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_category {
        req_builder = req_builder.query(&[("category", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_category_like {
        req_builder = req_builder.query(&[("categoryLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_version {
        req_builder = req_builder.query(&[("version", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_latest_version {
        req_builder = req_builder.query(&[("latestVersion", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_resource_name {
        req_builder = req_builder.query(&[("resourceName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_resource_name_like {
        req_builder = req_builder.query(&[("resourceNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_requirements_definition_id {
        req_builder = req_builder.query(&[("decisionRequirementsDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_requirements_definition_key {
        req_builder = req_builder.query(&[("decisionRequirementsDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_decision_requirements_definition {
        req_builder = req_builder.query(&[("withoutDecisionRequirementsDefinition", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_include_decision_definitions_without_tenant_id {
        req_builder = req_builder.query(&[("includeDecisionDefinitionsWithoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_version_tag {
        req_builder = req_builder.query(&[("versionTag", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_version_tag_like {
        req_builder = req_builder.query(&[("versionTagLike", &param_value.to_string())]);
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
        let entity: Option<GetDecisionDefinitionsCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Updates history time to live for decision definition. The field is used within [History cleanup](https://docs.operaton.org/docs/documentation/user-guide/process-engine/history/history-cleanup).
pub async fn update_history_time_to_live_by_decision_definition_id(configuration: &configuration::Configuration, id: &str, history_time_to_live_dto: Option<models::HistoryTimeToLiveDto>) -> Result<(), Error<UpdateHistoryTimeToLiveByDecisionDefinitionIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_history_time_to_live_dto = history_time_to_live_dto;

    let uri_str = format!("{}/decision-definition/{id}/history-time-to-live", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_history_time_to_live_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<UpdateHistoryTimeToLiveByDecisionDefinitionIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Updates the latest version of the decision definition which belongs to no tenant. The field is used within [History cleanup](https://docs.operaton.org/docs/documentation/user-guide/process-engine/history/history-cleanup).
pub async fn update_history_time_to_live_by_decision_definition_key(configuration: &configuration::Configuration, key: &str, history_time_to_live_dto: Option<models::HistoryTimeToLiveDto>) -> Result<(), Error<UpdateHistoryTimeToLiveByDecisionDefinitionKeyError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_body_history_time_to_live_dto = history_time_to_live_dto;

    let uri_str = format!("{}/decision-definition/key/{key}/history-time-to-live", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_history_time_to_live_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<UpdateHistoryTimeToLiveByDecisionDefinitionKeyError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Updates the latest version of the decision definition for tenant. The field is used within [History cleanup](https://docs.operaton.org/docs/documentation/user-guide/process-engine/history/history-cleanup). The value of the update is mandatory by default and does not allow `null` values. To enable them, please set the feature flag `enforceHistoryTimeToLive` to `false`. Read more in [Configuration Properties] (https://docs.operaton.org/docs/documentation/reference/deployment-descriptors/tags/process-engine#configuration-properties)
pub async fn update_history_time_to_live_by_decision_definition_key_and_tenant(configuration: &configuration::Configuration, key: &str, tenant_id: &str, history_time_to_live_dto: Option<models::HistoryTimeToLiveDto>) -> Result<(), Error<UpdateHistoryTimeToLiveByDecisionDefinitionKeyAndTenantError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_path_tenant_id = tenant_id;
    let p_body_history_time_to_live_dto = history_time_to_live_dto;

    let uri_str = format!("{}/decision-definition/key/{key}/tenant-id/{tenant_id}/history-time-to-live", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?, tenant_id=crate::apis::path_segment(p_path_tenant_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_history_time_to_live_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<UpdateHistoryTimeToLiveByDecisionDefinitionKeyAndTenantError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

