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
pub async fn delete_async(configuration: &configuration::Configuration, delete_historic_decision_instances_dto: Option<models::DeleteHistoricDecisionInstancesDto>) -> Result<models::BatchDto, Error<DeleteAsyncError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_body_delete_historic_decision_instances_dto = delete_historic_decision_instances_dto;

    let uri_str = format!("{}/history/decision-instance/delete", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_delete_historic_decision_instances_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::BatchDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::BatchDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<DeleteAsyncError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves a historic decision instance by id, according to the  `HistoricDecisionInstance` interface in the engine.
pub async fn get_historic_decision_instance(configuration: &configuration::Configuration, id: &str, include_inputs: Option<bool>, include_outputs: Option<bool>, disable_binary_fetching: Option<bool>, disable_custom_object_deserialization: Option<bool>) -> Result<models::HistoricDecisionInstanceDto, Error<GetHistoricDecisionInstanceError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_query_include_inputs = include_inputs;
    let p_query_include_outputs = include_outputs;
    let p_query_disable_binary_fetching = disable_binary_fetching;
    let p_query_disable_custom_object_deserialization = disable_custom_object_deserialization;

    let uri_str = format!("{}/history/decision-instance/{id}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_include_inputs {
        req_builder = req_builder.query(&[("includeInputs", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_include_outputs {
        req_builder = req_builder.query(&[("includeOutputs", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_disable_binary_fetching {
        req_builder = req_builder.query(&[("disableBinaryFetching", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_disable_custom_object_deserialization {
        req_builder = req_builder.query(&[("disableCustomObjectDeserialization", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::HistoricDecisionInstanceDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::HistoricDecisionInstanceDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetHistoricDecisionInstanceError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for historic decision instances that fulfill the given parameters.  The size of the result set can be retrieved by using the  [Get Historic Decision Instance Count](#tag/Historic-Decision-Instance/operation/getHistoricDecisionInstancesCount)  method.
pub async fn get_historic_decision_instances(configuration: &configuration::Configuration, decision_instance_id: Option<&str>, decision_instance_id_in: Option<&str>, decision_definition_id: Option<&str>, decision_definition_id_in: Option<&str>, decision_definition_key: Option<&str>, decision_definition_key_in: Option<&str>, decision_definition_name: Option<&str>, decision_definition_name_like: Option<&str>, process_definition_id: Option<&str>, process_definition_key: Option<&str>, process_instance_id: Option<&str>, case_definition_id: Option<&str>, case_definition_key: Option<&str>, case_instance_id: Option<&str>, activity_id_in: Option<&str>, activity_instance_id_in: Option<&str>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, evaluated_before: Option<chrono::DateTime<chrono::FixedOffset>>, evaluated_after: Option<chrono::DateTime<chrono::FixedOffset>>, user_id: Option<&str>, root_decision_instance_id: Option<&str>, root_decision_instances_only: Option<bool>, decision_requirements_definition_id: Option<&str>, decision_requirements_definition_key: Option<&str>, include_inputs: Option<bool>, include_outputs: Option<bool>, disable_binary_fetching: Option<bool>, disable_custom_object_deserialization: Option<bool>, sort_by: Option<&str>, sort_order: Option<&str>, first_result: Option<i32>, max_results: Option<i32>) -> Result<Vec<models::HistoricDecisionInstanceDto>, Error<GetHistoricDecisionInstancesError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_decision_instance_id = decision_instance_id;
    let p_query_decision_instance_id_in = decision_instance_id_in;
    let p_query_decision_definition_id = decision_definition_id;
    let p_query_decision_definition_id_in = decision_definition_id_in;
    let p_query_decision_definition_key = decision_definition_key;
    let p_query_decision_definition_key_in = decision_definition_key_in;
    let p_query_decision_definition_name = decision_definition_name;
    let p_query_decision_definition_name_like = decision_definition_name_like;
    let p_query_process_definition_id = process_definition_id;
    let p_query_process_definition_key = process_definition_key;
    let p_query_process_instance_id = process_instance_id;
    let p_query_case_definition_id = case_definition_id;
    let p_query_case_definition_key = case_definition_key;
    let p_query_case_instance_id = case_instance_id;
    let p_query_activity_id_in = activity_id_in;
    let p_query_activity_instance_id_in = activity_instance_id_in;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_evaluated_before = evaluated_before;
    let p_query_evaluated_after = evaluated_after;
    let p_query_user_id = user_id;
    let p_query_root_decision_instance_id = root_decision_instance_id;
    let p_query_root_decision_instances_only = root_decision_instances_only;
    let p_query_decision_requirements_definition_id = decision_requirements_definition_id;
    let p_query_decision_requirements_definition_key = decision_requirements_definition_key;
    let p_query_include_inputs = include_inputs;
    let p_query_include_outputs = include_outputs;
    let p_query_disable_binary_fetching = disable_binary_fetching;
    let p_query_disable_custom_object_deserialization = disable_custom_object_deserialization;
    let p_query_sort_by = sort_by;
    let p_query_sort_order = sort_order;
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;

    let uri_str = format!("{}/history/decision-instance", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_decision_instance_id {
        req_builder = req_builder.query(&[("decisionInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_instance_id_in {
        req_builder = req_builder.query(&[("decisionInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_definition_id {
        req_builder = req_builder.query(&[("decisionDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_definition_id_in {
        req_builder = req_builder.query(&[("decisionDefinitionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_definition_key {
        req_builder = req_builder.query(&[("decisionDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_definition_key_in {
        req_builder = req_builder.query(&[("decisionDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_definition_name {
        req_builder = req_builder.query(&[("decisionDefinitionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_definition_name_like {
        req_builder = req_builder.query(&[("decisionDefinitionNameLike", &param_value.to_string())]);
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
    if let Some(ref param_value) = p_query_case_definition_id {
        req_builder = req_builder.query(&[("caseDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_definition_key {
        req_builder = req_builder.query(&[("caseDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_activity_id_in {
        req_builder = req_builder.query(&[("activityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_activity_instance_id_in {
        req_builder = req_builder.query(&[("activityInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_evaluated_before {
        req_builder = req_builder.query(&[("evaluatedBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_evaluated_after {
        req_builder = req_builder.query(&[("evaluatedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_user_id {
        req_builder = req_builder.query(&[("userId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_root_decision_instance_id {
        req_builder = req_builder.query(&[("rootDecisionInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_root_decision_instances_only {
        req_builder = req_builder.query(&[("rootDecisionInstancesOnly", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_requirements_definition_id {
        req_builder = req_builder.query(&[("decisionRequirementsDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_requirements_definition_key {
        req_builder = req_builder.query(&[("decisionRequirementsDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_include_inputs {
        req_builder = req_builder.query(&[("includeInputs", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_include_outputs {
        req_builder = req_builder.query(&[("includeOutputs", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_disable_binary_fetching {
        req_builder = req_builder.query(&[("disableBinaryFetching", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_disable_custom_object_deserialization {
        req_builder = req_builder.query(&[("disableCustomObjectDeserialization", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricDecisionInstanceDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricDecisionInstanceDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetHistoricDecisionInstancesError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for the number of historic decision instances that fulfill the given parameters.  Takes the same parameters as the  [Get Historic Decision Instances](#tag/Historic-Decision-Instance/operation/getHistoricDecisionInstances)  method.
pub async fn get_historic_decision_instances_count(configuration: &configuration::Configuration, decision_instance_id: Option<&str>, decision_instance_id_in: Option<&str>, decision_definition_id: Option<&str>, decision_definition_id_in: Option<&str>, decision_definition_key: Option<&str>, decision_definition_key_in: Option<&str>, decision_definition_name: Option<&str>, decision_definition_name_like: Option<&str>, process_definition_id: Option<&str>, process_definition_key: Option<&str>, process_instance_id: Option<&str>, case_definition_id: Option<&str>, case_definition_key: Option<&str>, case_instance_id: Option<&str>, activity_id_in: Option<&str>, activity_instance_id_in: Option<&str>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, evaluated_before: Option<chrono::DateTime<chrono::FixedOffset>>, evaluated_after: Option<chrono::DateTime<chrono::FixedOffset>>, user_id: Option<&str>, root_decision_instance_id: Option<&str>, root_decision_instances_only: Option<bool>, decision_requirements_definition_id: Option<&str>, decision_requirements_definition_key: Option<&str>) -> Result<models::CountResultDto, Error<GetHistoricDecisionInstancesCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_decision_instance_id = decision_instance_id;
    let p_query_decision_instance_id_in = decision_instance_id_in;
    let p_query_decision_definition_id = decision_definition_id;
    let p_query_decision_definition_id_in = decision_definition_id_in;
    let p_query_decision_definition_key = decision_definition_key;
    let p_query_decision_definition_key_in = decision_definition_key_in;
    let p_query_decision_definition_name = decision_definition_name;
    let p_query_decision_definition_name_like = decision_definition_name_like;
    let p_query_process_definition_id = process_definition_id;
    let p_query_process_definition_key = process_definition_key;
    let p_query_process_instance_id = process_instance_id;
    let p_query_case_definition_id = case_definition_id;
    let p_query_case_definition_key = case_definition_key;
    let p_query_case_instance_id = case_instance_id;
    let p_query_activity_id_in = activity_id_in;
    let p_query_activity_instance_id_in = activity_instance_id_in;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_evaluated_before = evaluated_before;
    let p_query_evaluated_after = evaluated_after;
    let p_query_user_id = user_id;
    let p_query_root_decision_instance_id = root_decision_instance_id;
    let p_query_root_decision_instances_only = root_decision_instances_only;
    let p_query_decision_requirements_definition_id = decision_requirements_definition_id;
    let p_query_decision_requirements_definition_key = decision_requirements_definition_key;

    let uri_str = format!("{}/history/decision-instance/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_decision_instance_id {
        req_builder = req_builder.query(&[("decisionInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_instance_id_in {
        req_builder = req_builder.query(&[("decisionInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_definition_id {
        req_builder = req_builder.query(&[("decisionDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_definition_id_in {
        req_builder = req_builder.query(&[("decisionDefinitionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_definition_key {
        req_builder = req_builder.query(&[("decisionDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_definition_key_in {
        req_builder = req_builder.query(&[("decisionDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_definition_name {
        req_builder = req_builder.query(&[("decisionDefinitionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_definition_name_like {
        req_builder = req_builder.query(&[("decisionDefinitionNameLike", &param_value.to_string())]);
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
    if let Some(ref param_value) = p_query_case_definition_id {
        req_builder = req_builder.query(&[("caseDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_definition_key {
        req_builder = req_builder.query(&[("caseDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_activity_id_in {
        req_builder = req_builder.query(&[("activityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_activity_instance_id_in {
        req_builder = req_builder.query(&[("activityInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_evaluated_before {
        req_builder = req_builder.query(&[("evaluatedBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_evaluated_after {
        req_builder = req_builder.query(&[("evaluatedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = p_query_user_id {
        req_builder = req_builder.query(&[("userId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_root_decision_instance_id {
        req_builder = req_builder.query(&[("rootDecisionInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_root_decision_instances_only {
        req_builder = req_builder.query(&[("rootDecisionInstancesOnly", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_requirements_definition_id {
        req_builder = req_builder.query(&[("decisionRequirementsDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_decision_requirements_definition_key {
        req_builder = req_builder.query(&[("decisionRequirementsDefinitionKey", &param_value.to_string())]);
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
        let entity: Option<GetHistoricDecisionInstancesCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Sets the removal time to multiple historic decision instances asynchronously (batch).  At least `historicDecisionInstanceIds` or `historicDecisionInstanceQuery` has to be provided. If both are provided, all instances matching query criterion and instances from the list will be updated with a removal time.
pub async fn set_removal_time_async_historic_decision_instance(configuration: &configuration::Configuration, set_removal_time_to_historic_decision_instances_dto: Option<models::SetRemovalTimeToHistoricDecisionInstancesDto>) -> Result<models::BatchDto, Error<SetRemovalTimeAsyncHistoricDecisionInstanceError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_body_set_removal_time_to_historic_decision_instances_dto = set_removal_time_to_historic_decision_instances_dto;

    let uri_str = format!("{}/history/decision-instance/set-removal-time", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_set_removal_time_to_historic_decision_instances_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::BatchDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::BatchDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<SetRemovalTimeAsyncHistoricDecisionInstanceError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

