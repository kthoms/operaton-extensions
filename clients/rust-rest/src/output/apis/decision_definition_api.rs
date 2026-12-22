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

/// struct for passing parameters to the method [`evaluate_decision_by_id`]
#[derive(Clone, Debug)]
pub struct EvaluateDecisionByIdParams {
    /// The id of the decision definition to be evaluated.
    pub id: String,
    pub evaluate_decision_dto: Option<models::EvaluateDecisionDto>
}

impl EvaluateDecisionByIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, evaluate_decision_dto: None }
    }
}

/// struct for passing parameters to the method [`evaluate_decision_by_key`]
#[derive(Clone, Debug)]
pub struct EvaluateDecisionByKeyParams {
    /// The key of the decision definition (the latest version thereof) to be evaluated.
    pub key: String,
    pub evaluate_decision_dto: Option<models::EvaluateDecisionDto>
}

impl EvaluateDecisionByKeyParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String) -> Self {
        Self { key, evaluate_decision_dto: None }
    }
}

/// struct for passing parameters to the method [`evaluate_decision_by_key_and_tenant`]
#[derive(Clone, Debug)]
pub struct EvaluateDecisionByKeyAndTenantParams {
    /// The key of the decision definition (the latest version thereof) to be evaluated.
    pub key: String,
    /// The id of the tenant the decision definition belongs to.
    pub tenant_id: String,
    pub evaluate_decision_dto: Option<models::EvaluateDecisionDto>
}

impl EvaluateDecisionByKeyAndTenantParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String, tenant_id: String) -> Self {
        Self { key, tenant_id, evaluate_decision_dto: None }
    }
}

/// struct for passing parameters to the method [`get_decision_definition_by_id`]
#[derive(Clone, Debug)]
pub struct GetDecisionDefinitionByIdParams {
    /// The id of the decision definition to be retrieved.
    pub id: String
}

impl GetDecisionDefinitionByIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_decision_definition_by_key`]
#[derive(Clone, Debug)]
pub struct GetDecisionDefinitionByKeyParams {
    /// The key of the decision definition (the latest version thereof) to be retrieved.
    pub key: String
}

impl GetDecisionDefinitionByKeyParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String) -> Self {
        Self { key }
    }
}

/// struct for passing parameters to the method [`get_decision_definition_by_key_and_tenant_id`]
#[derive(Clone, Debug)]
pub struct GetDecisionDefinitionByKeyAndTenantIdParams {
    /// The key of the decision definition (the latest version thereof) to be retrieved.
    pub key: String,
    /// The id of the tenant the decision definition belongs to.
    pub tenant_id: String
}

impl GetDecisionDefinitionByKeyAndTenantIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String, tenant_id: String) -> Self {
        Self { key, tenant_id }
    }
}

/// struct for passing parameters to the method [`get_decision_definition_diagram`]
#[derive(Clone, Debug)]
pub struct GetDecisionDefinitionDiagramParams {
    /// The id of the process definition.
    pub id: String
}

impl GetDecisionDefinitionDiagramParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_decision_definition_diagram_by_key`]
#[derive(Clone, Debug)]
pub struct GetDecisionDefinitionDiagramByKeyParams {
    /// The key of the decision definition (the latest version thereof) to be retrieved.
    pub key: String
}

impl GetDecisionDefinitionDiagramByKeyParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String) -> Self {
        Self { key }
    }
}

/// struct for passing parameters to the method [`get_decision_definition_diagram_by_key_and_tenant`]
#[derive(Clone, Debug)]
pub struct GetDecisionDefinitionDiagramByKeyAndTenantParams {
    /// The key of the decision definition (the latest version thereof) to be retrieved.
    pub key: String,
    /// The id of the tenant the decision definition belongs to.
    pub tenant_id: String
}

impl GetDecisionDefinitionDiagramByKeyAndTenantParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String, tenant_id: String) -> Self {
        Self { key, tenant_id }
    }
}

/// struct for passing parameters to the method [`get_decision_definition_dmn_xml_by_id`]
#[derive(Clone, Debug)]
pub struct GetDecisionDefinitionDmnXmlByIdParams {
    /// The id of the decision definition.
    pub id: String
}

impl GetDecisionDefinitionDmnXmlByIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_decision_definition_dmn_xml_by_key`]
#[derive(Clone, Debug)]
pub struct GetDecisionDefinitionDmnXmlByKeyParams {
    /// The key of the decision definition (the latest version thereof).
    pub key: String
}

impl GetDecisionDefinitionDmnXmlByKeyParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String) -> Self {
        Self { key }
    }
}

/// struct for passing parameters to the method [`get_decision_definition_dmn_xml_by_key_and_tenant`]
#[derive(Clone, Debug)]
pub struct GetDecisionDefinitionDmnXmlByKeyAndTenantParams {
    /// The key of the decision definition (the latest version thereof).
    pub key: String,
    /// The id of the tenant the decision definition belongs to.
    pub tenant_id: String
}

impl GetDecisionDefinitionDmnXmlByKeyAndTenantParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String, tenant_id: String) -> Self {
        Self { key, tenant_id }
    }
}

/// struct for passing parameters to the method [`get_decision_definitions`]
#[derive(Clone, Debug, Default)]
pub struct GetDecisionDefinitionsParams {
    /// Sort the results lexicographically by a given criterion. Must be used in conjunction with the sortOrder parameter.
    pub sort_by: Option<String>,
    /// Sort the results in a given order. Values may be asc for ascending order or desc for descending order. Must be used in conjunction with the sortBy parameter.
    pub sort_order: Option<String>,
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>,
    /// Filter by decision definition id.
    pub decision_definition_id: Option<String>,
    /// Filter by decision definition ids.
    pub decision_definition_id_in: Option<String>,
    /// Filter by decision definition name.
    pub name: Option<String>,
    /// Filter by decision definition names that the parameter is a substring of.
    pub name_like: Option<String>,
    /// Filter by the deployment the id belongs to.
    pub deployment_id: Option<String>,
    /// Filter by the deploy time of the deployment the decision definition belongs to. Only selects decision definitions that have been deployed after (exclusive) a specific time.
    pub deployed_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Filter by the deploy time of the deployment the decision definition belongs to. Only selects decision definitions that have been deployed at a specific time (exact match).
    pub deployed_at: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Filter by decision definition key, i.e., the id in the DMN 1.0 XML. Exact match.
    pub key: Option<String>,
    /// Filter by decision definition keys that the parameter is a substring of.
    pub key_like: Option<String>,
    /// Filter by decision definition category. Exact match.
    pub category: Option<String>,
    /// Filter by decision definition categories that the parameter is a substring of.
    pub category_like: Option<String>,
    /// Filter by decision definition version.
    pub version: Option<i32>,
    /// Only include those decision definitions that are latest versions. Value may only be `true`, as `false` is the default behavior.
    pub latest_version: Option<bool>,
    /// Filter by the name of the decision definition resource. Exact match.
    pub resource_name: Option<String>,
    /// Filter by names of those decision definition resources that the parameter is a substring of.
    pub resource_name_like: Option<String>,
    /// Filter by the id of the decision requirements definition this decision definition belongs to.
    pub decision_requirements_definition_id: Option<String>,
    /// Filter by the key of the decision requirements definition this decision definition belongs to.
    pub decision_requirements_definition_key: Option<String>,
    /// Only include decision definitions which does not belongs to any decision requirements definition. Value may only be `true`, as `false` is the default behavior.
    pub without_decision_requirements_definition: Option<bool>,
    /// Filter by a comma-separated list of `Strings`. A decision definition must have one of the given tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include decision definitions which belong to no tenant. Value can effectively only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Include decision definitions which belong to no tenant. Can be used in combination with `tenantIdIn`. Value may only be `true`, as `false` is the default behavior.
    pub include_decision_definitions_without_tenant_id: Option<bool>,
    /// Filter by the version tag.
    pub version_tag: Option<String>,
    /// Filter by the version tags of those decision definition resources that the parameter is a substring of.
    pub version_tag_like: Option<String>
}

/// struct for passing parameters to the method [`get_decision_definitions_count`]
#[derive(Clone, Debug, Default)]
pub struct GetDecisionDefinitionsCountParams {
    /// Filter by decision definition id.
    pub decision_definition_id: Option<String>,
    /// Filter by decision definition ids.
    pub decision_definition_id_in: Option<String>,
    /// Filter by decision definition name.
    pub name: Option<String>,
    /// Filter by decision definition names that the parameter is a substring of.
    pub name_like: Option<String>,
    /// Filter by the deployment the id belongs to.
    pub deployment_id: Option<String>,
    /// Filter by the deploy time of the deployment the decision definition belongs to. Only selects decision definitions that have been deployed after (exclusive) a specific time.
    pub deployed_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Filter by the deploy time of the deployment the decision definition belongs to. Only selects decision definitions that have been deployed at a specific time (exact match).
    pub deployed_at: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Filter by decision definition key, i.e., the id in the DMN 1.0 XML. Exact match.
    pub key: Option<String>,
    /// Filter by decision definition keys that the parameter is a substring of.
    pub key_like: Option<String>,
    /// Filter by decision definition category. Exact match.
    pub category: Option<String>,
    /// Filter by decision definition categories that the parameter is a substring of.
    pub category_like: Option<String>,
    /// Filter by decision definition version.
    pub version: Option<i32>,
    /// Only include those decision definitions that are latest versions. Value may only be `true`, as `false` is the default behavior.
    pub latest_version: Option<bool>,
    /// Filter by the name of the decision definition resource. Exact match.
    pub resource_name: Option<String>,
    /// Filter by names of those decision definition resources that the parameter is a substring of.
    pub resource_name_like: Option<String>,
    /// Filter by the id of the decision requirements definition this decision definition belongs to.
    pub decision_requirements_definition_id: Option<String>,
    /// Filter by the key of the decision requirements definition this decision definition belongs to.
    pub decision_requirements_definition_key: Option<String>,
    /// Only include decision definitions which does not belongs to any decision requirements definition. Value may only be `true`, as `false` is the default behavior.
    pub without_decision_requirements_definition: Option<bool>,
    /// Filter by a comma-separated list of `Strings`. A decision definition must have one of the given tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include decision definitions which belong to no tenant. Value can effectively only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Include decision definitions which belong to no tenant. Can be used in combination with `tenantIdIn`. Value may only be `true`, as `false` is the default behavior.
    pub include_decision_definitions_without_tenant_id: Option<bool>,
    /// Filter by the version tag.
    pub version_tag: Option<String>,
    /// Filter by the version tags of those decision definition resources that the parameter is a substring of.
    pub version_tag_like: Option<String>
}

/// struct for passing parameters to the method [`update_history_time_to_live_by_decision_definition_id`]
#[derive(Clone, Debug)]
pub struct UpdateHistoryTimeToLiveByDecisionDefinitionIdParams {
    /// The id of the decision definition to change history time to live.
    pub id: String,
    pub history_time_to_live_dto: Option<models::HistoryTimeToLiveDto>
}

impl UpdateHistoryTimeToLiveByDecisionDefinitionIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, history_time_to_live_dto: None }
    }
}

/// struct for passing parameters to the method [`update_history_time_to_live_by_decision_definition_key`]
#[derive(Clone, Debug)]
pub struct UpdateHistoryTimeToLiveByDecisionDefinitionKeyParams {
    /// The key of the decision definitions to change history time to live.
    pub key: String,
    pub history_time_to_live_dto: Option<models::HistoryTimeToLiveDto>
}

impl UpdateHistoryTimeToLiveByDecisionDefinitionKeyParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String) -> Self {
        Self { key, history_time_to_live_dto: None }
    }
}

/// struct for passing parameters to the method [`update_history_time_to_live_by_decision_definition_key_and_tenant`]
#[derive(Clone, Debug)]
pub struct UpdateHistoryTimeToLiveByDecisionDefinitionKeyAndTenantParams {
    /// The key of the decision definitions to change history time to live.
    pub key: String,
    /// The id of the tenant the decision definition belongs to.
    pub tenant_id: String,
    pub history_time_to_live_dto: Option<models::HistoryTimeToLiveDto>
}

impl UpdateHistoryTimeToLiveByDecisionDefinitionKeyAndTenantParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String, tenant_id: String) -> Self {
        Self { key, tenant_id, history_time_to_live_dto: None }
    }
}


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
pub async fn evaluate_decision_by_id(configuration: &configuration::Configuration, params: EvaluateDecisionByIdParams) -> Result<Vec<std::collections::HashMap<String, models::VariableValueDto>>, Error<EvaluateDecisionByIdError>> {

    let uri_str = format!("{}/decision-definition/{id}/evaluate", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.evaluate_decision_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;std::collections::HashMap&lt;String, models::VariableValueDto&gt;&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;std::collections::HashMap&lt;String, models::VariableValueDto&gt;&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Evaluates the latest version of the decision definition which belongs to no tenant. The input values of the decision have to be supplied in the request body.
pub async fn evaluate_decision_by_key(configuration: &configuration::Configuration, params: EvaluateDecisionByKeyParams) -> Result<Vec<std::collections::HashMap<String, models::VariableValueDto>>, Error<EvaluateDecisionByKeyError>> {

    let uri_str = format!("{}/decision-definition/key/{key}/evaluate", configuration.base_path, key=crate::apis::path_segment(&params.key)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.evaluate_decision_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;std::collections::HashMap&lt;String, models::VariableValueDto&gt;&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;std::collections::HashMap&lt;String, models::VariableValueDto&gt;&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Evaluates the latest version of the decision definition for tenant. The input values of the decision have to be supplied in the request body.
pub async fn evaluate_decision_by_key_and_tenant(configuration: &configuration::Configuration, params: EvaluateDecisionByKeyAndTenantParams) -> Result<Vec<std::collections::HashMap<String, models::VariableValueDto>>, Error<EvaluateDecisionByKeyAndTenantError>> {

    let uri_str = format!("{}/decision-definition/key/{key}/tenant-id/{tenant_id}/evaluate", configuration.base_path, key=crate::apis::path_segment(&params.key)?, tenant_id=crate::apis::path_segment(&params.tenant_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.evaluate_decision_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;std::collections::HashMap&lt;String, models::VariableValueDto&gt;&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;std::collections::HashMap&lt;String, models::VariableValueDto&gt;&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves a decision definition by id, according to the `DecisionDefinition` interface in the engine.
pub async fn get_decision_definition_by_id(configuration: &configuration::Configuration, params: GetDecisionDefinitionByIdParams) -> Result<models::DecisionDefinitionDto, Error<GetDecisionDefinitionByIdError>> {

    let uri_str = format!("{}/decision-definition/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::DecisionDefinitionDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::DecisionDefinitionDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the latest version of the decision definition which belongs to no tenant.
pub async fn get_decision_definition_by_key(configuration: &configuration::Configuration, params: GetDecisionDefinitionByKeyParams) -> Result<models::DecisionDefinitionDto, Error<GetDecisionDefinitionByKeyError>> {

    let uri_str = format!("{}/decision-definition/key/{key}", configuration.base_path, key=crate::apis::path_segment(&params.key)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::DecisionDefinitionDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::DecisionDefinitionDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the latest version of the decision definition for tenant
pub async fn get_decision_definition_by_key_and_tenant_id(configuration: &configuration::Configuration, params: GetDecisionDefinitionByKeyAndTenantIdParams) -> Result<models::DecisionDefinitionDto, Error<GetDecisionDefinitionByKeyAndTenantIdError>> {

    let uri_str = format!("{}/decision-definition/key/{key}/tenant-id/{tenant_id}", configuration.base_path, key=crate::apis::path_segment(&params.key)?, tenant_id=crate::apis::path_segment(&params.tenant_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::DecisionDefinitionDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::DecisionDefinitionDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the diagram of a decision definition.
pub async fn get_decision_definition_diagram(configuration: &configuration::Configuration, params: GetDecisionDefinitionDiagramParams) -> Result<Option<reqwest::Response>, Error<GetDecisionDefinitionDiagramError>> {

    let uri_str = format!("{}/decision-definition/{id}/diagram", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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

/// Returns the diagram for the latest version of the decision definition which belongs to no tenant
pub async fn get_decision_definition_diagram_by_key(configuration: &configuration::Configuration, params: GetDecisionDefinitionDiagramByKeyParams) -> Result<Option<reqwest::Response>, Error<GetDecisionDefinitionDiagramByKeyError>> {

    let uri_str = format!("{}/decision-definition/key/{key}/diagram", configuration.base_path, key=crate::apis::path_segment(&params.key)?);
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

/// Returns the XML of the latest version of the decision definition for tenant.
pub async fn get_decision_definition_diagram_by_key_and_tenant(configuration: &configuration::Configuration, params: GetDecisionDefinitionDiagramByKeyAndTenantParams) -> Result<Option<reqwest::Response>, Error<GetDecisionDefinitionDiagramByKeyAndTenantError>> {

    let uri_str = format!("{}/decision-definition/key/{key}/tenant-id/{tenant_id}/diagram", configuration.base_path, key=crate::apis::path_segment(&params.key)?, tenant_id=crate::apis::path_segment(&params.tenant_id)?);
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

/// Retrieves the DMN XML of a decision definition.
pub async fn get_decision_definition_dmn_xml_by_id(configuration: &configuration::Configuration, params: GetDecisionDefinitionDmnXmlByIdParams) -> Result<models::DecisionDefinitionDiagramDto, Error<GetDecisionDefinitionDmnXmlByIdError>> {

    let uri_str = format!("{}/decision-definition/{id}/xml", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::DecisionDefinitionDiagramDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::DecisionDefinitionDiagramDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the XML for the latest version of the decision definition which belongs to no tenant.
pub async fn get_decision_definition_dmn_xml_by_key(configuration: &configuration::Configuration, params: GetDecisionDefinitionDmnXmlByKeyParams) -> Result<models::DecisionDefinitionDiagramDto, Error<GetDecisionDefinitionDmnXmlByKeyError>> {

    let uri_str = format!("{}/decision-definition/key/{key}/xml", configuration.base_path, key=crate::apis::path_segment(&params.key)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::DecisionDefinitionDiagramDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::DecisionDefinitionDiagramDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the XML of the latest version of the decision definition for tenant
pub async fn get_decision_definition_dmn_xml_by_key_and_tenant(configuration: &configuration::Configuration, params: GetDecisionDefinitionDmnXmlByKeyAndTenantParams) -> Result<models::DecisionDefinitionDiagramDto, Error<GetDecisionDefinitionDmnXmlByKeyAndTenantError>> {

    let uri_str = format!("{}/decision-definition/key/{key}/tenant-id/{tenant_id}/xml", configuration.base_path, key=crate::apis::path_segment(&params.key)?, tenant_id=crate::apis::path_segment(&params.tenant_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::DecisionDefinitionDiagramDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::DecisionDefinitionDiagramDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for decision definitions that fulfill given parameters. Parameters may be the properties of decision definitions, such as the name, key or version. The size of the result set can be retrieved by using the [Get Decision Definition Count](#tag/Decision-Definition/operation/getDecisionDefinitionsCount) method.
pub async fn get_decision_definitions(configuration: &configuration::Configuration, params: GetDecisionDefinitionsParams) -> Result<Vec<models::DecisionDefinitionDto>, Error<GetDecisionDefinitionsError>> {

    let uri_str = format!("{}/decision-definition", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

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
    if let Some(ref param_value) = params.decision_definition_id {
        req_builder = req_builder.query(&[("decisionDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_definition_id_in {
        req_builder = req_builder.query(&[("decisionDefinitionIdIn", &param_value.to_string())]);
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
    if let Some(ref param_value) = params.deployed_after {
        req_builder = req_builder.query(&[("deployedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.deployed_at {
        req_builder = req_builder.query(&[("deployedAt", &crate::dates::format_date(param_value)?)]);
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
    if let Some(ref param_value) = params.decision_requirements_definition_id {
        req_builder = req_builder.query(&[("decisionRequirementsDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_requirements_definition_key {
        req_builder = req_builder.query(&[("decisionRequirementsDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_decision_requirements_definition {
        req_builder = req_builder.query(&[("withoutDecisionRequirementsDefinition", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.include_decision_definitions_without_tenant_id {
        req_builder = req_builder.query(&[("includeDecisionDefinitionsWithoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.version_tag {
        req_builder = req_builder.query(&[("versionTag", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.version_tag_like {
        req_builder = req_builder.query(&[("versionTagLike", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::DecisionDefinitionDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::DecisionDefinitionDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Requests the number of decision definitions that fulfill the query criteria. Takes the same filtering parameters as the [Get Decision Definition](#tag/Decision-Definition/operation/getDecisionDefinitions) method.
pub async fn get_decision_definitions_count(configuration: &configuration::Configuration, params: GetDecisionDefinitionsCountParams) -> Result<models::CountResultDto, Error<GetDecisionDefinitionsCountError>> {

    let uri_str = format!("{}/decision-definition/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.decision_definition_id {
        req_builder = req_builder.query(&[("decisionDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_definition_id_in {
        req_builder = req_builder.query(&[("decisionDefinitionIdIn", &param_value.to_string())]);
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
    if let Some(ref param_value) = params.deployed_after {
        req_builder = req_builder.query(&[("deployedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.deployed_at {
        req_builder = req_builder.query(&[("deployedAt", &crate::dates::format_date(param_value)?)]);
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
    if let Some(ref param_value) = params.decision_requirements_definition_id {
        req_builder = req_builder.query(&[("decisionRequirementsDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_requirements_definition_key {
        req_builder = req_builder.query(&[("decisionRequirementsDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_decision_requirements_definition {
        req_builder = req_builder.query(&[("withoutDecisionRequirementsDefinition", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.include_decision_definitions_without_tenant_id {
        req_builder = req_builder.query(&[("includeDecisionDefinitionsWithoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.version_tag {
        req_builder = req_builder.query(&[("versionTag", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.version_tag_like {
        req_builder = req_builder.query(&[("versionTagLike", &param_value.to_string())]);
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

/// Updates history time to live for decision definition. The field is used within [History cleanup](https://docs.operaton.org/docs/documentation/user-guide/process-engine/history/history-cleanup).
pub async fn update_history_time_to_live_by_decision_definition_id(configuration: &configuration::Configuration, params: UpdateHistoryTimeToLiveByDecisionDefinitionIdParams) -> Result<(), Error<UpdateHistoryTimeToLiveByDecisionDefinitionIdError>> {

    let uri_str = format!("{}/decision-definition/{id}/history-time-to-live", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.history_time_to_live_dto);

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

/// Updates the latest version of the decision definition which belongs to no tenant. The field is used within [History cleanup](https://docs.operaton.org/docs/documentation/user-guide/process-engine/history/history-cleanup).
pub async fn update_history_time_to_live_by_decision_definition_key(configuration: &configuration::Configuration, params: UpdateHistoryTimeToLiveByDecisionDefinitionKeyParams) -> Result<(), Error<UpdateHistoryTimeToLiveByDecisionDefinitionKeyError>> {

    let uri_str = format!("{}/decision-definition/key/{key}/history-time-to-live", configuration.base_path, key=crate::apis::path_segment(&params.key)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.history_time_to_live_dto);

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

/// Updates the latest version of the decision definition for tenant. The field is used within [History cleanup](https://docs.operaton.org/docs/documentation/user-guide/process-engine/history/history-cleanup). The value of the update is mandatory by default and does not allow `null` values. To enable them, please set the feature flag `enforceHistoryTimeToLive` to `false`. Read more in [Configuration Properties] (https://docs.operaton.org/docs/documentation/reference/deployment-descriptors/tags/process-engine#configuration-properties)
pub async fn update_history_time_to_live_by_decision_definition_key_and_tenant(configuration: &configuration::Configuration, params: UpdateHistoryTimeToLiveByDecisionDefinitionKeyAndTenantParams) -> Result<(), Error<UpdateHistoryTimeToLiveByDecisionDefinitionKeyAndTenantError>> {

    let uri_str = format!("{}/decision-definition/key/{key}/tenant-id/{tenant_id}/history-time-to-live", configuration.base_path, key=crate::apis::path_segment(&params.key)?, tenant_id=crate::apis::path_segment(&params.tenant_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.history_time_to_live_dto);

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


impl crate::error::ErrorEntity for EvaluateDecisionByIdError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for EvaluateDecisionByKeyError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for EvaluateDecisionByKeyAndTenantError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetDecisionDefinitionByIdError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetDecisionDefinitionByKeyError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetDecisionDefinitionByKeyAndTenantIdError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetDecisionDefinitionDiagramError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetDecisionDefinitionDiagramByKeyError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetDecisionDefinitionDiagramByKeyAndTenantError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetDecisionDefinitionDmnXmlByIdError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetDecisionDefinitionDmnXmlByKeyError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetDecisionDefinitionDmnXmlByKeyAndTenantError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetDecisionDefinitionsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetDecisionDefinitionsCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for UpdateHistoryTimeToLiveByDecisionDefinitionIdError {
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

impl crate::error::ErrorEntity for UpdateHistoryTimeToLiveByDecisionDefinitionKeyError {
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

impl crate::error::ErrorEntity for UpdateHistoryTimeToLiveByDecisionDefinitionKeyAndTenantError {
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
