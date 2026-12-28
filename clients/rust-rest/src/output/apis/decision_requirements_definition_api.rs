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

/// struct for passing parameters to the method [`get_decision_requirements_definition_by_id`]
#[derive(Clone, Debug)]
pub struct GetDecisionRequirementsDefinitionByIdParams {
    /// The id of the decision requirements definition to be retrieved.
    pub id: String
}

impl GetDecisionRequirementsDefinitionByIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_decision_requirements_definition_by_key`]
#[derive(Clone, Debug)]
pub struct GetDecisionRequirementsDefinitionByKeyParams {
    /// The key of the decision requirements definition (the latest version thereof) to be retrieved.
    pub key: String
}

impl GetDecisionRequirementsDefinitionByKeyParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String) -> Self {
        Self { key }
    }
}

/// struct for passing parameters to the method [`get_decision_requirements_definition_by_key_and_tenant_id`]
#[derive(Clone, Debug)]
pub struct GetDecisionRequirementsDefinitionByKeyAndTenantIdParams {
    /// The key of the decision requirements definition (the latest version thereof) to be retrieved.
    pub key: String,
    /// The id of the tenant to which the decision requirements definition belongs to.
    pub tenant_id: String
}

impl GetDecisionRequirementsDefinitionByKeyAndTenantIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String, tenant_id: String) -> Self {
        Self { key, tenant_id }
    }
}

/// struct for passing parameters to the method [`get_decision_requirements_definition_diagram_by_id`]
#[derive(Clone, Debug)]
pub struct GetDecisionRequirementsDefinitionDiagramByIdParams {
    /// The id of the decision requirements definition.
    pub id: String
}

impl GetDecisionRequirementsDefinitionDiagramByIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_decision_requirements_definition_diagram_by_key`]
#[derive(Clone, Debug)]
pub struct GetDecisionRequirementsDefinitionDiagramByKeyParams {
    /// The key of the decision requirements definition (the latest version thereof) to be retrieved.
    pub key: String
}

impl GetDecisionRequirementsDefinitionDiagramByKeyParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String) -> Self {
        Self { key }
    }
}

/// struct for passing parameters to the method [`get_decision_requirements_definition_diagram_by_key_and_tenant_id`]
#[derive(Clone, Debug)]
pub struct GetDecisionRequirementsDefinitionDiagramByKeyAndTenantIdParams {
    /// The key of the decision requirements definition (the latest version thereof) to be retrieved.
    pub key: String,
    /// The id of the tenant to which the decision requirements definition belongs to.
    pub tenant_id: String
}

impl GetDecisionRequirementsDefinitionDiagramByKeyAndTenantIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String, tenant_id: String) -> Self {
        Self { key, tenant_id }
    }
}

/// struct for passing parameters to the method [`get_decision_requirements_definition_dmn_xml_by_id`]
#[derive(Clone, Debug)]
pub struct GetDecisionRequirementsDefinitionDmnXmlByIdParams {
    /// The id of the decision requirements definition.
    pub id: String
}

impl GetDecisionRequirementsDefinitionDmnXmlByIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_decision_requirements_definition_dmn_xml_by_key`]
#[derive(Clone, Debug)]
pub struct GetDecisionRequirementsDefinitionDmnXmlByKeyParams {
    /// The key of the decision requirements definition (the latest version thereof) to be retrieved.
    pub key: String
}

impl GetDecisionRequirementsDefinitionDmnXmlByKeyParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String) -> Self {
        Self { key }
    }
}

/// struct for passing parameters to the method [`get_decision_requirements_definition_dmn_xml_by_key_and_tenant_id`]
#[derive(Clone, Debug)]
pub struct GetDecisionRequirementsDefinitionDmnXmlByKeyAndTenantIdParams {
    /// The key of the decision requirements definition (the latest version thereof) to be retrieved.
    pub key: String,
    /// The id of the tenant to which the decision requirements definition belongs to.
    pub tenant_id: String
}

impl GetDecisionRequirementsDefinitionDmnXmlByKeyAndTenantIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String, tenant_id: String) -> Self {
        Self { key, tenant_id }
    }
}

/// struct for passing parameters to the method [`get_decision_requirements_definitions`]
#[derive(Clone, Debug, Default)]
pub struct GetDecisionRequirementsDefinitionsParams {
    /// Filter by decision requirements definition id.
    pub decision_requirements_definition_id: Option<String>,
    /// Filter by decision requirements definition ids.
    pub decision_requirements_definition_id_in: Option<String>,
    /// Filter by decision requirements definition name.
    pub name: Option<String>,
    /// Filter by decision requirements definition names that the parameter is a substring of.
    pub name_like: Option<String>,
    /// Filter by the id of the deployment a decision requirement definition belongs to.
    pub deployment_id: Option<String>,
    /// Filter by decision requirements definition key, i.e., the id in the DMN 1.3 XML. Exact match.
    pub key: Option<String>,
    /// Filter by decision requirements definition keys that the parameter is a substring of.
    pub key_like: Option<String>,
    /// Filter by decision requirements definition category. Exact match.
    pub category: Option<String>,
    /// Filter by decision requirements definition categories that the parameter is a substring of.
    pub category_like: Option<String>,
    /// Filter by decision requirements definition version.
    pub version: Option<i32>,
    /// Only include those decision requirements definitions that are latest versions. Value may only be `true`, as `false` is the default behavior.
    pub latest_version: Option<bool>,
    /// Filter by the name of the decision requirements definition resource. Exact match.
    pub resource_name: Option<String>,
    /// Filter by names of those decision requirements definition resources that the parameter is a substring of.
    pub resource_name_like: Option<String>,
    /// Filter by a comma-separated list of tenant ids. A decision requirements definition must have one of the given tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include decision requirements definitions which belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Include decision requirements definitions which belong to no tenant. Can be used in combination with `tenantIdIn`. Value may only be `true`, as `false` is the default behavior.
    pub include_decision_requirements_definitions_without_tenant_id: Option<bool>,
    /// Sort the results lexicographically by a given criterion. Must be used in conjunction with the sortOrder parameter.
    pub sort_by: Option<String>,
    /// Sort the results in a given order. Values may be asc for ascending order or desc for descending order. Must be used in conjunction with the sortBy parameter.
    pub sort_order: Option<String>,
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>
}

/// struct for passing parameters to the method [`get_decision_requirements_definitions_count`]
#[derive(Clone, Debug, Default)]
pub struct GetDecisionRequirementsDefinitionsCountParams {
    /// Filter by decision requirements definition id.
    pub decision_requirements_definition_id: Option<String>,
    /// Filter by decision requirements definition ids.
    pub decision_requirements_definition_id_in: Option<String>,
    /// Filter by decision requirements definition name.
    pub name: Option<String>,
    /// Filter by decision requirements definition names that the parameter is a substring of.
    pub name_like: Option<String>,
    /// Filter by the id of the deployment a decision requirement definition belongs to.
    pub deployment_id: Option<String>,
    /// Filter by decision requirements definition key, i.e., the id in the DMN 1.3 XML. Exact match.
    pub key: Option<String>,
    /// Filter by decision requirements definition keys that the parameter is a substring of.
    pub key_like: Option<String>,
    /// Filter by decision requirements definition category. Exact match.
    pub category: Option<String>,
    /// Filter by decision requirements definition categories that the parameter is a substring of.
    pub category_like: Option<String>,
    /// Filter by decision requirements definition version.
    pub version: Option<i32>,
    /// Only include those decision requirements definitions that are latest versions. Value may only be `true`, as `false` is the default behavior.
    pub latest_version: Option<bool>,
    /// Filter by the name of the decision requirements definition resource. Exact match.
    pub resource_name: Option<String>,
    /// Filter by names of those decision requirements definition resources that the parameter is a substring of.
    pub resource_name_like: Option<String>,
    /// Filter by a comma-separated list of tenant ids. A decision requirements definition must have one of the given tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include decision requirements definitions which belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Include decision requirements definitions which belong to no tenant. Can be used in combination with `tenantIdIn`. Value may only be `true`, as `false` is the default behavior.
    pub include_decision_requirements_definitions_without_tenant_id: Option<bool>
}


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
pub async fn get_decision_requirements_definition_by_id(configuration: &configuration::Configuration, params: GetDecisionRequirementsDefinitionByIdParams) -> Result<models::DecisionRequirementsDefinitionDto, Error<GetDecisionRequirementsDefinitionByIdError>> {

    let uri_str = format!("{}/decision-requirements-definition/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::DecisionRequirementsDefinitionDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::DecisionRequirementsDefinitionDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves a decision requirements definition according to the `DecisionRequirementsDefinition` interface in the engine.  Returns the latest version of the decision requirements definition  which belongs to no tenant.
pub async fn get_decision_requirements_definition_by_key(configuration: &configuration::Configuration, params: GetDecisionRequirementsDefinitionByKeyParams) -> Result<models::DecisionRequirementsDefinitionDto, Error<GetDecisionRequirementsDefinitionByKeyError>> {

    let uri_str = format!("{}/decision-requirements-definition/key/{key}", configuration.base_path, key=crate::apis::path_segment(&params.key)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::DecisionRequirementsDefinitionDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::DecisionRequirementsDefinitionDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves a decision requirements definition according to the `DecisionRequirementsDefinition` interface in the engine. Returns the latest version of the decision requirements definition  for a tenant.
pub async fn get_decision_requirements_definition_by_key_and_tenant_id(configuration: &configuration::Configuration, params: GetDecisionRequirementsDefinitionByKeyAndTenantIdParams) -> Result<models::DecisionRequirementsDefinitionDto, Error<GetDecisionRequirementsDefinitionByKeyAndTenantIdError>> {

    let uri_str = format!("{}/decision-requirements-definition/key/{key}/tenant-id/{tenant_id}", configuration.base_path, key=crate::apis::path_segment(&params.key)?, tenant_id=crate::apis::path_segment(&params.tenant_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::DecisionRequirementsDefinitionDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::DecisionRequirementsDefinitionDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the diagram of a decision requirements definition.
pub async fn get_decision_requirements_definition_diagram_by_id(configuration: &configuration::Configuration, params: GetDecisionRequirementsDefinitionDiagramByIdParams) -> Result<Option<reqwest::Response>, Error<GetDecisionRequirementsDefinitionDiagramByIdError>> {

    let uri_str = format!("{}/decision-requirements-definition/{id}/diagram", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        if status == reqwest::StatusCode::NO_CONTENT {
            return Ok(None);
        }
        Ok(Some(resp))
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the diagram of a decision requirements definition. Returns the diagram for the latest version of the decision requirements  definition which belongs to no tenant.
pub async fn get_decision_requirements_definition_diagram_by_key(configuration: &configuration::Configuration, params: GetDecisionRequirementsDefinitionDiagramByKeyParams) -> Result<Option<reqwest::Response>, Error<GetDecisionRequirementsDefinitionDiagramByKeyError>> {

    let uri_str = format!("{}/decision-requirements-definition/key/{key}/diagram", configuration.base_path, key=crate::apis::path_segment(&params.key)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        if status == reqwest::StatusCode::NO_CONTENT {
            return Ok(None);
        }
        Ok(Some(resp))
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the diagram of a decision requirements definition. Returns the diagram of the latest version of the decision requirements  definition for a tenant.
pub async fn get_decision_requirements_definition_diagram_by_key_and_tenant_id(configuration: &configuration::Configuration, params: GetDecisionRequirementsDefinitionDiagramByKeyAndTenantIdParams) -> Result<Option<reqwest::Response>, Error<GetDecisionRequirementsDefinitionDiagramByKeyAndTenantIdError>> {

    let uri_str = format!("{}/decision-requirements-definition/key/{key}/tenant-id/{tenant_id}/diagram", configuration.base_path, key=crate::apis::path_segment(&params.key)?, tenant_id=crate::apis::path_segment(&params.tenant_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        if status == reqwest::StatusCode::NO_CONTENT {
            return Ok(None);
        }
        Ok(Some(resp))
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the DMN XML of a decision requirements definition.
pub async fn get_decision_requirements_definition_dmn_xml_by_id(configuration: &configuration::Configuration, params: GetDecisionRequirementsDefinitionDmnXmlByIdParams) -> Result<models::DecisionRequirementsDefinitionXmlDto, Error<GetDecisionRequirementsDefinitionDmnXmlByIdError>> {

    let uri_str = format!("{}/decision-requirements-definition/{id}/xml", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::DecisionRequirementsDefinitionXmlDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::DecisionRequirementsDefinitionXmlDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the DMN XML of a decision requirements definition. Returns the XML for the latest version of the decision requirements  definition which belongs to no tenant.
pub async fn get_decision_requirements_definition_dmn_xml_by_key(configuration: &configuration::Configuration, params: GetDecisionRequirementsDefinitionDmnXmlByKeyParams) -> Result<models::DecisionRequirementsDefinitionXmlDto, Error<GetDecisionRequirementsDefinitionDmnXmlByKeyError>> {

    let uri_str = format!("{}/decision-requirements-definition/key/{key}/xml", configuration.base_path, key=crate::apis::path_segment(&params.key)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::DecisionRequirementsDefinitionXmlDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::DecisionRequirementsDefinitionXmlDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the DMN XML of a decision requirements definition. Returns the XML of the latest version of the decision requirements  definition for a tenant.
pub async fn get_decision_requirements_definition_dmn_xml_by_key_and_tenant_id(configuration: &configuration::Configuration, params: GetDecisionRequirementsDefinitionDmnXmlByKeyAndTenantIdParams) -> Result<models::DecisionRequirementsDefinitionXmlDto, Error<GetDecisionRequirementsDefinitionDmnXmlByKeyAndTenantIdError>> {

    let uri_str = format!("{}/decision-requirements-definition/key/{key}/tenant-id/{tenant_id}/xml", configuration.base_path, key=crate::apis::path_segment(&params.key)?, tenant_id=crate::apis::path_segment(&params.tenant_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::DecisionRequirementsDefinitionXmlDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::DecisionRequirementsDefinitionXmlDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for decision requirements definitions that fulfill given parameters. Parameters may be the properties of decision requirements definitions, such as the name, key or version.  The size of the result set can be retrieved by using the [Get Decision Requirements Definition Count](#tag/Decision-Requirements-Definition/operation/getDecisionRequirementsDefinitionsCount) method.
pub async fn get_decision_requirements_definitions(configuration: &configuration::Configuration, params: GetDecisionRequirementsDefinitionsParams) -> Result<Vec<models::DecisionRequirementsDefinitionDto>, Error<GetDecisionRequirementsDefinitionsError>> {

    let uri_str = format!("{}/decision-requirements-definition", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.decision_requirements_definition_id {
        req_builder = req_builder.query(&[("decisionRequirementsDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_requirements_definition_id_in {
        req_builder = req_builder.query(&[("decisionRequirementsDefinitionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.name {
        req_builder = req_builder.query(&[("name", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.name_like {
        req_builder = req_builder.query(&[("nameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.deployment_id {
        req_builder = req_builder.query(&[("deploymentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.key {
        req_builder = req_builder.query(&[("key", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.key_like {
        req_builder = req_builder.query(&[("keyLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.category {
        req_builder = req_builder.query(&[("category", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.category_like {
        req_builder = req_builder.query(&[("categoryLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.version {
        req_builder = req_builder.query(&[("version", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.latest_version {
        req_builder = req_builder.query(&[("latestVersion", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.resource_name {
        req_builder = req_builder.query(&[("resourceName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.resource_name_like {
        req_builder = req_builder.query(&[("resourceNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.include_decision_requirements_definitions_without_tenant_id {
        req_builder = req_builder.query(&[("includeDecisionRequirementsDefinitionsWithoutTenantId", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::DecisionRequirementsDefinitionDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::DecisionRequirementsDefinitionDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Requests the number of decision requirements definitions that fulfill the query criteria. Takes the same filtering parameters as the [Get Decision Requirements Definitions](#tag/Decision-Requirements-Definition/operation/getDecisionRequirementsDefinitions) method.
pub async fn get_decision_requirements_definitions_count(configuration: &configuration::Configuration, params: GetDecisionRequirementsDefinitionsCountParams) -> Result<models::CountResultDto, Error<GetDecisionRequirementsDefinitionsCountError>> {

    let uri_str = format!("{}/decision-requirements-definition/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.decision_requirements_definition_id {
        req_builder = req_builder.query(&[("decisionRequirementsDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_requirements_definition_id_in {
        req_builder = req_builder.query(&[("decisionRequirementsDefinitionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.name {
        req_builder = req_builder.query(&[("name", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.name_like {
        req_builder = req_builder.query(&[("nameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.deployment_id {
        req_builder = req_builder.query(&[("deploymentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.key {
        req_builder = req_builder.query(&[("key", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.key_like {
        req_builder = req_builder.query(&[("keyLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.category {
        req_builder = req_builder.query(&[("category", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.category_like {
        req_builder = req_builder.query(&[("categoryLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.version {
        req_builder = req_builder.query(&[("version", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.latest_version {
        req_builder = req_builder.query(&[("latestVersion", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.resource_name {
        req_builder = req_builder.query(&[("resourceName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.resource_name_like {
        req_builder = req_builder.query(&[("resourceNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.include_decision_requirements_definitions_without_tenant_id {
        req_builder = req_builder.query(&[("includeDecisionRequirementsDefinitionsWithoutTenantId", &param_value.to_string())]);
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


impl crate::error::ErrorEntity for GetDecisionRequirementsDefinitionByIdError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetDecisionRequirementsDefinitionByKeyError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetDecisionRequirementsDefinitionByKeyAndTenantIdError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetDecisionRequirementsDefinitionDiagramByIdError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetDecisionRequirementsDefinitionDiagramByKeyError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetDecisionRequirementsDefinitionDiagramByKeyAndTenantIdError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetDecisionRequirementsDefinitionDmnXmlByIdError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetDecisionRequirementsDefinitionDmnXmlByKeyError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetDecisionRequirementsDefinitionDmnXmlByKeyAndTenantIdError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetDecisionRequirementsDefinitionsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetDecisionRequirementsDefinitionsCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}
