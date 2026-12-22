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


/// struct for typed errors of method [`get_decision_requirements_definition_by_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDecisionRequirementsDefinitionByIdError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_decision_requirements_definition_by_key`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDecisionRequirementsDefinitionByKeyError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_decision_requirements_definition_by_key_and_tenant_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDecisionRequirementsDefinitionByKeyAndTenantIdError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_decision_requirements_definition_diagram_by_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDecisionRequirementsDefinitionDiagramByIdError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_decision_requirements_definition_diagram_by_key`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDecisionRequirementsDefinitionDiagramByKeyError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_decision_requirements_definition_diagram_by_key_and_tenant_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDecisionRequirementsDefinitionDiagramByKeyAndTenantIdError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_decision_requirements_definition_dmn_xml_by_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDecisionRequirementsDefinitionDmnXmlByIdError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_decision_requirements_definition_dmn_xml_by_key`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDecisionRequirementsDefinitionDmnXmlByKeyError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_decision_requirements_definition_dmn_xml_by_key_and_tenant_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDecisionRequirementsDefinitionDmnXmlByKeyAndTenantIdError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_decision_requirements_definitions`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDecisionRequirementsDefinitionsError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_decision_requirements_definitions_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDecisionRequirementsDefinitionsCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Retrieves a decision requirements definition according to the `DecisionRequirementsDefinition` interface in the engine.
pub async fn get_decision_requirements_definition_by_id(configuration: &configuration::Configuration, id: &str) -> Result<models::DecisionRequirementsDefinitionDto, Error<GetDecisionRequirementsDefinitionByIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/decision-requirements-definition/{id}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::DecisionRequirementsDefinitionDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::DecisionRequirementsDefinitionDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetDecisionRequirementsDefinitionByIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves a decision requirements definition according to the `DecisionRequirementsDefinition` interface in the engine.  Returns the latest version of the decision requirements definition  which belongs to no tenant.
pub async fn get_decision_requirements_definition_by_key(configuration: &configuration::Configuration, key: &str) -> Result<models::DecisionRequirementsDefinitionDto, Error<GetDecisionRequirementsDefinitionByKeyError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;

    let uri_str = format!("{}/decision-requirements-definition/key/{key}", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::DecisionRequirementsDefinitionDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::DecisionRequirementsDefinitionDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetDecisionRequirementsDefinitionByKeyError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves a decision requirements definition according to the `DecisionRequirementsDefinition` interface in the engine. Returns the latest version of the decision requirements definition  for a tenant.
pub async fn get_decision_requirements_definition_by_key_and_tenant_id(configuration: &configuration::Configuration, key: &str, tenant_id: &str) -> Result<models::DecisionRequirementsDefinitionDto, Error<GetDecisionRequirementsDefinitionByKeyAndTenantIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_path_tenant_id = tenant_id;

    let uri_str = format!("{}/decision-requirements-definition/key/{key}/tenant-id/{tenant_id}", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?, tenant_id=crate::apis::path_segment(p_path_tenant_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::DecisionRequirementsDefinitionDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::DecisionRequirementsDefinitionDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetDecisionRequirementsDefinitionByKeyAndTenantIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the diagram of a decision requirements definition.
pub async fn get_decision_requirements_definition_diagram_by_id(configuration: &configuration::Configuration, id: &str) -> Result<reqwest::Response, Error<GetDecisionRequirementsDefinitionDiagramByIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/decision-requirements-definition/{id}/diagram", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
        let entity: Option<GetDecisionRequirementsDefinitionDiagramByIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the diagram of a decision requirements definition. Returns the diagram for the latest version of the decision requirements  definition which belongs to no tenant.
pub async fn get_decision_requirements_definition_diagram_by_key(configuration: &configuration::Configuration, key: &str) -> Result<reqwest::Response, Error<GetDecisionRequirementsDefinitionDiagramByKeyError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;

    let uri_str = format!("{}/decision-requirements-definition/key/{key}/diagram", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?);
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
        let entity: Option<GetDecisionRequirementsDefinitionDiagramByKeyError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the diagram of a decision requirements definition. Returns the diagram of the latest version of the decision requirements  definition for a tenant.
pub async fn get_decision_requirements_definition_diagram_by_key_and_tenant_id(configuration: &configuration::Configuration, key: &str, tenant_id: &str) -> Result<reqwest::Response, Error<GetDecisionRequirementsDefinitionDiagramByKeyAndTenantIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_path_tenant_id = tenant_id;

    let uri_str = format!("{}/decision-requirements-definition/key/{key}/tenant-id/{tenant_id}/diagram", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?, tenant_id=crate::apis::path_segment(p_path_tenant_id)?);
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
        let entity: Option<GetDecisionRequirementsDefinitionDiagramByKeyAndTenantIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the DMN XML of a decision requirements definition.
pub async fn get_decision_requirements_definition_dmn_xml_by_id(configuration: &configuration::Configuration, id: &str) -> Result<models::DecisionRequirementsDefinitionXmlDto, Error<GetDecisionRequirementsDefinitionDmnXmlByIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/decision-requirements-definition/{id}/xml", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::DecisionRequirementsDefinitionXmlDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::DecisionRequirementsDefinitionXmlDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetDecisionRequirementsDefinitionDmnXmlByIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the DMN XML of a decision requirements definition. Returns the XML for the latest version of the decision requirements  definition which belongs to no tenant.
pub async fn get_decision_requirements_definition_dmn_xml_by_key(configuration: &configuration::Configuration, key: &str) -> Result<models::DecisionRequirementsDefinitionXmlDto, Error<GetDecisionRequirementsDefinitionDmnXmlByKeyError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;

    let uri_str = format!("{}/decision-requirements-definition/key/{key}/xml", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::DecisionRequirementsDefinitionXmlDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::DecisionRequirementsDefinitionXmlDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetDecisionRequirementsDefinitionDmnXmlByKeyError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the DMN XML of a decision requirements definition. Returns the XML of the latest version of the decision requirements  definition for a tenant.
pub async fn get_decision_requirements_definition_dmn_xml_by_key_and_tenant_id(configuration: &configuration::Configuration, key: &str, tenant_id: &str) -> Result<models::DecisionRequirementsDefinitionXmlDto, Error<GetDecisionRequirementsDefinitionDmnXmlByKeyAndTenantIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_path_tenant_id = tenant_id;

    let uri_str = format!("{}/decision-requirements-definition/key/{key}/tenant-id/{tenant_id}/xml", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?, tenant_id=crate::apis::path_segment(p_path_tenant_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::DecisionRequirementsDefinitionXmlDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::DecisionRequirementsDefinitionXmlDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetDecisionRequirementsDefinitionDmnXmlByKeyAndTenantIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for decision requirements definitions that fulfill given parameters. Parameters may be the properties of decision requirements definitions, such as the name, key or version.  The size of the result set can be retrieved by using the [Get Decision Requirements Definition Count](#tag/Decision-Requirements-Definition/operation/getDecisionRequirementsDefinitionsCount) method.
pub async fn get_decision_requirements_definitions(configuration: &configuration::Configuration, decision_requirements_definition_id: Option<&str>, decision_requirements_definition_id_in: Option<&str>, name: Option<&str>, name_like: Option<&str>, deployment_id: Option<&str>, key: Option<&str>, key_like: Option<&str>, category: Option<&str>, category_like: Option<&str>, version: Option<i32>, latest_version: Option<bool>, resource_name: Option<&str>, resource_name_like: Option<&str>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, include_decision_requirements_definitions_without_tenant_id: Option<bool>, sort_by: Option<&str>, sort_order: Option<&str>, first_result: Option<i32>, max_results: Option<i32>) -> Result<Vec<models::DecisionRequirementsDefinitionDto>, Error<GetDecisionRequirementsDefinitionsError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_decision_requirements_definition_id = decision_requirements_definition_id;
    let p_query_decision_requirements_definition_id_in = decision_requirements_definition_id_in;
    let p_query_name = name;
    let p_query_name_like = name_like;
    let p_query_deployment_id = deployment_id;
    let p_query_key = key;
    let p_query_key_like = key_like;
    let p_query_category = category;
    let p_query_category_like = category_like;
    let p_query_version = version;
    let p_query_latest_version = latest_version;
    let p_query_resource_name = resource_name;
    let p_query_resource_name_like = resource_name_like;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_include_decision_requirements_definitions_without_tenant_id = include_decision_requirements_definitions_without_tenant_id;
    let p_query_sort_by = sort_by;
    let p_query_sort_order = sort_order;
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;

    let uri_str = format!("{}/decision-requirements-definition", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_decision_requirements_definition_id {
        req_builder = req_builder.query(&[("decisionRequirementsDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_requirements_definition_id_in {
        req_builder = req_builder.query(&[("decisionRequirementsDefinitionIdIn", &param_value.to_string())]);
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
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_include_decision_requirements_definitions_without_tenant_id {
        req_builder = req_builder.query(&[("includeDecisionRequirementsDefinitionsWithoutTenantId", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::DecisionRequirementsDefinitionDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::DecisionRequirementsDefinitionDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetDecisionRequirementsDefinitionsError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Requests the number of decision requirements definitions that fulfill the query criteria. Takes the same filtering parameters as the [Get Decision Requirements Definitions](#tag/Decision-Requirements-Definition/operation/getDecisionRequirementsDefinitions) method.
pub async fn get_decision_requirements_definitions_count(configuration: &configuration::Configuration, decision_requirements_definition_id: Option<&str>, decision_requirements_definition_id_in: Option<&str>, name: Option<&str>, name_like: Option<&str>, deployment_id: Option<&str>, key: Option<&str>, key_like: Option<&str>, category: Option<&str>, category_like: Option<&str>, version: Option<i32>, latest_version: Option<bool>, resource_name: Option<&str>, resource_name_like: Option<&str>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, include_decision_requirements_definitions_without_tenant_id: Option<bool>) -> Result<models::CountResultDto, Error<GetDecisionRequirementsDefinitionsCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_decision_requirements_definition_id = decision_requirements_definition_id;
    let p_query_decision_requirements_definition_id_in = decision_requirements_definition_id_in;
    let p_query_name = name;
    let p_query_name_like = name_like;
    let p_query_deployment_id = deployment_id;
    let p_query_key = key;
    let p_query_key_like = key_like;
    let p_query_category = category;
    let p_query_category_like = category_like;
    let p_query_version = version;
    let p_query_latest_version = latest_version;
    let p_query_resource_name = resource_name;
    let p_query_resource_name_like = resource_name_like;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_include_decision_requirements_definitions_without_tenant_id = include_decision_requirements_definitions_without_tenant_id;

    let uri_str = format!("{}/decision-requirements-definition/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_decision_requirements_definition_id {
        req_builder = req_builder.query(&[("decisionRequirementsDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_requirements_definition_id_in {
        req_builder = req_builder.query(&[("decisionRequirementsDefinitionIdIn", &param_value.to_string())]);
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
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_include_decision_requirements_definitions_without_tenant_id {
        req_builder = req_builder.query(&[("includeDecisionRequirementsDefinitionsWithoutTenantId", &param_value.to_string())]);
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
        let entity: Option<GetDecisionRequirementsDefinitionsCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

