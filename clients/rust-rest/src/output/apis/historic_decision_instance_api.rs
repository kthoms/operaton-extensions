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

/// struct for passing parameters to the method [`delete_async`]
#[derive(Clone, Debug, Default)]
pub struct DeleteAsyncParams {
    pub delete_historic_decision_instances_dto: Option<models::DeleteHistoricDecisionInstancesDto>
}

/// struct for passing parameters to the method [`get_historic_decision_instance`]
#[derive(Clone, Debug)]
pub struct GetHistoricDecisionInstanceParams {
    /// The id of the historic decision instance to be retrieved.
    pub id: String,
    /// Include input values in the result. Value may only be `true`, as `false` is the default behavior.
    pub include_inputs: Option<bool>,
    /// Include output values in the result. Value may only be `true`, as `false` is the default behavior.
    pub include_outputs: Option<bool>,
    /// Disables fetching of byte array input and output values. Value may only be `true`, as `false` is the default behavior.
    pub disable_binary_fetching: Option<bool>,
    /// Disables deserialization of input and output values that are custom objects. Value may only be `true`, as `false` is the default behavior.
    pub disable_custom_object_deserialization: Option<bool>
}

impl GetHistoricDecisionInstanceParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, include_inputs: None, include_outputs: None, disable_binary_fetching: None, disable_custom_object_deserialization: None }
    }
}

/// struct for passing parameters to the method [`get_historic_decision_instances`]
#[derive(Clone, Debug, Default)]
pub struct GetHistoricDecisionInstancesParams {
    /// Filter by decision instance id.
    pub decision_instance_id: Option<String>,
    /// Filter by decision instance ids. Must be a comma-separated list of decision instance ids.
    pub decision_instance_id_in: Option<String>,
    /// Filter by the decision definition the instances belongs to.
    pub decision_definition_id: Option<String>,
    /// Filter by the decision definitions the instances belongs to. Must be a comma-separated list of decision definition ids.
    pub decision_definition_id_in: Option<String>,
    /// Filter by the key of the decision definition the instances belongs to.
    pub decision_definition_key: Option<String>,
    /// Filter by the keys of the decision definition the instances belongs to. Must be a comma- separated list of decision definition keys.
    pub decision_definition_key_in: Option<String>,
    /// Filter by the name of the decision definition the instances belongs to.
    pub decision_definition_name: Option<String>,
    /// Filter by the name of the decision definition the instances belongs to, that the parameter is a substring of.
    pub decision_definition_name_like: Option<String>,
    /// Filter by the process definition the instances belongs to.
    pub process_definition_id: Option<String>,
    /// Filter by the key of the process definition the instances belongs to.
    pub process_definition_key: Option<String>,
    /// Filter by the process instance the instances belongs to.
    pub process_instance_id: Option<String>,
    /// Filter by the case definition the instances belongs to.
    pub case_definition_id: Option<String>,
    /// Filter by the key of the case definition the instances belongs to.
    pub case_definition_key: Option<String>,
    /// Filter by the case instance the instances belongs to.
    pub case_instance_id: Option<String>,
    /// Filter by the activity ids the instances belongs to. Must be a comma-separated list of acitvity ids.
    pub activity_id_in: Option<String>,
    /// Filter by the activity instance ids the instances belongs to. Must be a comma-separated list of acitvity instance ids.
    pub activity_instance_id_in: Option<String>,
    /// Filter by a comma-separated list of tenant ids. A historic decision instance must have one of the given tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include historic decision instances that belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Restrict to instances that were evaluated before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM- dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub evaluated_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that were evaluated after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM- dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub evaluated_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that were evaluated by the given user.
    pub user_id: Option<String>,
    /// Restrict to instances that have a given root decision instance id. This also includes the decision instance with the given id.
    pub root_decision_instance_id: Option<String>,
    /// Restrict to instances those are the root decision instance of an evaluation. Value may only be `true`, as `false` is the default behavior.
    pub root_decision_instances_only: Option<bool>,
    /// Filter by the decision requirements definition the instances belongs to.
    pub decision_requirements_definition_id: Option<String>,
    /// Filter by the key of the decision requirements definition the instances belongs to.
    pub decision_requirements_definition_key: Option<String>,
    /// Include input values in the result. Value may only be `true`, as `false` is the default behavior.
    pub include_inputs: Option<bool>,
    /// Include output values in the result. Value may only be `true`, as `false` is the default behavior.
    pub include_outputs: Option<bool>,
    /// Disables fetching of byte array input and output values. Value may only be `true`, as `false` is the default behavior.
    pub disable_binary_fetching: Option<bool>,
    /// Disables deserialization of input and output values that are custom objects. Value may only be `true`, as `false` is the default behavior.
    pub disable_custom_object_deserialization: Option<bool>,
    /// Sort the results lexicographically by a given criterion. Must be used in conjunction with the sortOrder parameter.
    pub sort_by: Option<String>,
    /// Sort the results in a given order. Values may be asc for ascending order or desc for descending order. Must be used in conjunction with the sortBy parameter.
    pub sort_order: Option<String>,
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>
}

/// struct for passing parameters to the method [`get_historic_decision_instances_count`]
#[derive(Clone, Debug, Default)]
pub struct GetHistoricDecisionInstancesCountParams {
    /// Filter by decision instance id.
    pub decision_instance_id: Option<String>,
    /// Filter by decision instance ids. Must be a comma-separated list of decision instance ids.
    pub decision_instance_id_in: Option<String>,
    /// Filter by the decision definition the instances belongs to.
    pub decision_definition_id: Option<String>,
    /// Filter by the decision definitions the instances belongs to. Must be a comma-separated list of decision definition ids.
    pub decision_definition_id_in: Option<String>,
    /// Filter by the key of the decision definition the instances belongs to.
    pub decision_definition_key: Option<String>,
    /// Filter by the keys of the decision definition the instances belongs to. Must be a comma- separated list of decision definition keys.
    pub decision_definition_key_in: Option<String>,
    /// Filter by the name of the decision definition the instances belongs to.
    pub decision_definition_name: Option<String>,
    /// Filter by the name of the decision definition the instances belongs to, that the parameter is a substring of.
    pub decision_definition_name_like: Option<String>,
    /// Filter by the process definition the instances belongs to.
    pub process_definition_id: Option<String>,
    /// Filter by the key of the process definition the instances belongs to.
    pub process_definition_key: Option<String>,
    /// Filter by the process instance the instances belongs to.
    pub process_instance_id: Option<String>,
    /// Filter by the case definition the instances belongs to.
    pub case_definition_id: Option<String>,
    /// Filter by the key of the case definition the instances belongs to.
    pub case_definition_key: Option<String>,
    /// Filter by the case instance the instances belongs to.
    pub case_instance_id: Option<String>,
    /// Filter by the activity ids the instances belongs to. Must be a comma-separated list of acitvity ids.
    pub activity_id_in: Option<String>,
    /// Filter by the activity instance ids the instances belongs to. Must be a comma-separated list of acitvity instance ids.
    pub activity_instance_id_in: Option<String>,
    /// Filter by a comma-separated list of tenant ids. A historic decision instance must have one of the given tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include historic decision instances that belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Restrict to instances that were evaluated before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM- dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub evaluated_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that were evaluated after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM- dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub evaluated_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that were evaluated by the given user.
    pub user_id: Option<String>,
    /// Restrict to instances that have a given root decision instance id. This also includes the decision instance with the given id.
    pub root_decision_instance_id: Option<String>,
    /// Restrict to instances those are the root decision instance of an evaluation. Value may only be `true`, as `false` is the default behavior.
    pub root_decision_instances_only: Option<bool>,
    /// Filter by the decision requirements definition the instances belongs to.
    pub decision_requirements_definition_id: Option<String>,
    /// Filter by the key of the decision requirements definition the instances belongs to.
    pub decision_requirements_definition_key: Option<String>
}

/// struct for passing parameters to the method [`set_removal_time_async_historic_decision_instance`]
#[derive(Clone, Debug, Default)]
pub struct SetRemovalTimeAsyncHistoricDecisionInstanceParams {
    pub set_removal_time_to_historic_decision_instances_dto: Option<models::SetRemovalTimeToHistoricDecisionInstancesDto>
}


/// struct for typed errors of method [`delete_async`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteAsyncError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_decision_instance`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricDecisionInstanceError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_decision_instances`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricDecisionInstancesError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_decision_instances_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricDecisionInstancesCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`set_removal_time_async_historic_decision_instance`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SetRemovalTimeAsyncHistoricDecisionInstanceError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Delete multiple historic decision instances asynchronously (batch). At least `historicDecisionInstanceIds` or `historicDecisionInstanceQuery`  has to be provided. If both are provided then all instances matching query  criterion and instances from the list will be deleted.
pub async fn delete_async(configuration: &configuration::Configuration, params: DeleteAsyncParams) -> Result<models::BatchDto, Error<DeleteAsyncError>> {

    let uri_str = format!("{}/history/decision-instance/delete", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.delete_historic_decision_instances_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::BatchDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::BatchDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves a historic decision instance by id, according to the  `HistoricDecisionInstance` interface in the engine.
pub async fn get_historic_decision_instance(configuration: &configuration::Configuration, params: GetHistoricDecisionInstanceParams) -> Result<models::HistoricDecisionInstanceDto, Error<GetHistoricDecisionInstanceError>> {

    let uri_str = format!("{}/history/decision-instance/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.include_inputs {
        req_builder = req_builder.query(&[("includeInputs", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.include_outputs {
        req_builder = req_builder.query(&[("includeOutputs", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.disable_binary_fetching {
        req_builder = req_builder.query(&[("disableBinaryFetching", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.disable_custom_object_deserialization {
        req_builder = req_builder.query(&[("disableCustomObjectDeserialization", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::HistoricDecisionInstanceDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::HistoricDecisionInstanceDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for historic decision instances that fulfill the given parameters.  The size of the result set can be retrieved by using the  [Get Historic Decision Instance Count](#tag/Historic-Decision-Instance/operation/getHistoricDecisionInstancesCount)  method.
pub async fn get_historic_decision_instances(configuration: &configuration::Configuration, params: GetHistoricDecisionInstancesParams) -> Result<Vec<models::HistoricDecisionInstanceDto>, Error<GetHistoricDecisionInstancesError>> {

    let uri_str = format!("{}/history/decision-instance", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.decision_instance_id {
        req_builder = req_builder.query(&[("decisionInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_instance_id_in {
        req_builder = req_builder.query(&[("decisionInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_definition_id {
        req_builder = req_builder.query(&[("decisionDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_definition_id_in {
        req_builder = req_builder.query(&[("decisionDefinitionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_definition_key {
        req_builder = req_builder.query(&[("decisionDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_definition_key_in {
        req_builder = req_builder.query(&[("decisionDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_definition_name {
        req_builder = req_builder.query(&[("decisionDefinitionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_definition_name_like {
        req_builder = req_builder.query(&[("decisionDefinitionNameLike", &param_value.to_string())]);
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
    if let Some(ref param_value) = params.case_definition_id {
        req_builder = req_builder.query(&[("caseDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_definition_key {
        req_builder = req_builder.query(&[("caseDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_id_in {
        req_builder = req_builder.query(&[("activityIdIn", &param_value.to_string())]);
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
    if let Some(ref param_value) = params.evaluated_before {
        req_builder = req_builder.query(&[("evaluatedBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.evaluated_after {
        req_builder = req_builder.query(&[("evaluatedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.user_id {
        req_builder = req_builder.query(&[("userId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.root_decision_instance_id {
        req_builder = req_builder.query(&[("rootDecisionInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.root_decision_instances_only {
        req_builder = req_builder.query(&[("rootDecisionInstancesOnly", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_requirements_definition_id {
        req_builder = req_builder.query(&[("decisionRequirementsDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_requirements_definition_key {
        req_builder = req_builder.query(&[("decisionRequirementsDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.include_inputs {
        req_builder = req_builder.query(&[("includeInputs", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.include_outputs {
        req_builder = req_builder.query(&[("includeOutputs", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.disable_binary_fetching {
        req_builder = req_builder.query(&[("disableBinaryFetching", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.disable_custom_object_deserialization {
        req_builder = req_builder.query(&[("disableCustomObjectDeserialization", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricDecisionInstanceDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricDecisionInstanceDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of historic decision instances that fulfill the given parameters.  Takes the same parameters as the  [Get Historic Decision Instances](#tag/Historic-Decision-Instance/operation/getHistoricDecisionInstances)  method.
pub async fn get_historic_decision_instances_count(configuration: &configuration::Configuration, params: GetHistoricDecisionInstancesCountParams) -> Result<models::CountResultDto, Error<GetHistoricDecisionInstancesCountError>> {

    let uri_str = format!("{}/history/decision-instance/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.decision_instance_id {
        req_builder = req_builder.query(&[("decisionInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_instance_id_in {
        req_builder = req_builder.query(&[("decisionInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_definition_id {
        req_builder = req_builder.query(&[("decisionDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_definition_id_in {
        req_builder = req_builder.query(&[("decisionDefinitionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_definition_key {
        req_builder = req_builder.query(&[("decisionDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_definition_key_in {
        req_builder = req_builder.query(&[("decisionDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_definition_name {
        req_builder = req_builder.query(&[("decisionDefinitionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_definition_name_like {
        req_builder = req_builder.query(&[("decisionDefinitionNameLike", &param_value.to_string())]);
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
    if let Some(ref param_value) = params.case_definition_id {
        req_builder = req_builder.query(&[("caseDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_definition_key {
        req_builder = req_builder.query(&[("caseDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_id_in {
        req_builder = req_builder.query(&[("activityIdIn", &param_value.to_string())]);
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
    if let Some(ref param_value) = params.evaluated_before {
        req_builder = req_builder.query(&[("evaluatedBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.evaluated_after {
        req_builder = req_builder.query(&[("evaluatedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.user_id {
        req_builder = req_builder.query(&[("userId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.root_decision_instance_id {
        req_builder = req_builder.query(&[("rootDecisionInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.root_decision_instances_only {
        req_builder = req_builder.query(&[("rootDecisionInstancesOnly", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_requirements_definition_id {
        req_builder = req_builder.query(&[("decisionRequirementsDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.decision_requirements_definition_key {
        req_builder = req_builder.query(&[("decisionRequirementsDefinitionKey", &param_value.to_string())]);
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

/// Sets the removal time to multiple historic decision instances asynchronously (batch).  At least `historicDecisionInstanceIds` or `historicDecisionInstanceQuery` has to be provided. If both are provided, all instances matching query criterion and instances from the list will be updated with a removal time.
pub async fn set_removal_time_async_historic_decision_instance(configuration: &configuration::Configuration, params: SetRemovalTimeAsyncHistoricDecisionInstanceParams) -> Result<models::BatchDto, Error<SetRemovalTimeAsyncHistoricDecisionInstanceError>> {

    let uri_str = format!("{}/history/decision-instance/set-removal-time", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.set_removal_time_to_historic_decision_instances_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::BatchDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::BatchDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}


impl crate::error::ErrorEntity for DeleteAsyncError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetHistoricDecisionInstanceError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetHistoricDecisionInstancesError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetHistoricDecisionInstancesCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SetRemovalTimeAsyncHistoricDecisionInstanceError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}
