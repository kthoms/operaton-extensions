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


/// struct for typed errors of method [`delete_process_definition`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteProcessDefinitionError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`delete_process_definitions_by_key`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteProcessDefinitionsByKeyError {
    Status403(models::AuthorizationExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`delete_process_definitions_by_key_and_tenant_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteProcessDefinitionsByKeyAndTenantIdError {
    Status403(models::AuthorizationExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_activity_statistics`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetActivityStatisticsError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_activity_statistics_by_process_definition_key`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetActivityStatisticsByProcessDefinitionKeyError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_activity_statistics_by_process_definition_key_and_tenant_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetActivityStatisticsByProcessDefinitionKeyAndTenantIdError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_deployed_start_form`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDeployedStartFormError {
    Status400(models::ExceptionDto),
    Status403(models::AuthorizationExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_deployed_start_form_by_key`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDeployedStartFormByKeyError {
    Status400(models::ExceptionDto),
    Status403(models::AuthorizationExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_deployed_start_form_by_key_and_tenant_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDeployedStartFormByKeyAndTenantIdError {
    Status400(models::ExceptionDto),
    Status403(models::AuthorizationExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_latest_process_definition_by_tenant_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetLatestProcessDefinitionByTenantIdError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_process_definition`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetProcessDefinitionError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_process_definition_bpmn20_xml`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetProcessDefinitionBpmn20XmlError {
    Status400(models::ExceptionDto),
    Status403(models::AuthorizationExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_process_definition_bpmn20_xml_by_key`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetProcessDefinitionBpmn20XmlByKeyError {
    Status403(models::AuthorizationExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_process_definition_bpmn20_xml_by_key_and_tenant_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetProcessDefinitionBpmn20XmlByKeyAndTenantIdError {
    Status403(models::AuthorizationExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_process_definition_by_key`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetProcessDefinitionByKeyError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_process_definition_diagram`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetProcessDefinitionDiagramError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_process_definition_diagram_by_key`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetProcessDefinitionDiagramByKeyError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_process_definition_diagram_by_key_and_tenant_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetProcessDefinitionDiagramByKeyAndTenantIdError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_process_definition_statistics`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetProcessDefinitionStatisticsError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_process_definitions`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetProcessDefinitionsError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_process_definitions_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetProcessDefinitionsCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_rendered_start_form`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetRenderedStartFormError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_rendered_start_form_by_key`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetRenderedStartFormByKeyError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_rendered_start_form_by_key_and_tenant_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetRenderedStartFormByKeyAndTenantIdError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_start_form`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetStartFormError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_start_form_by_key`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetStartFormByKeyError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_start_form_by_key_and_tenant_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetStartFormByKeyAndTenantIdError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_start_form_variables`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetStartFormVariablesError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_start_form_variables_by_key`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetStartFormVariablesByKeyError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_start_form_variables_by_key_and_tenant_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetStartFormVariablesByKeyAndTenantIdError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_static_called_process_definitions`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetStaticCalledProcessDefinitionsError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`restart_process_instance`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum RestartProcessInstanceError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`restart_process_instance_async_operation`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum RestartProcessInstanceAsyncOperationError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`start_process_instance`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum StartProcessInstanceError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`start_process_instance_by_key`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum StartProcessInstanceByKeyError {
    Status400(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`start_process_instance_by_key_and_tenant_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum StartProcessInstanceByKeyAndTenantIdError {
    Status400(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`submit_form`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SubmitFormError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`submit_form_by_key`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SubmitFormByKeyError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`submit_form_by_key_and_tenant_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SubmitFormByKeyAndTenantIdError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`update_history_time_to_live_by_process_definition_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum UpdateHistoryTimeToLiveByProcessDefinitionIdError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`update_history_time_to_live_by_process_definition_key`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum UpdateHistoryTimeToLiveByProcessDefinitionKeyError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`update_history_time_to_live_by_process_definition_key_and_tenant_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum UpdateHistoryTimeToLiveByProcessDefinitionKeyAndTenantIdError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`update_process_definition_suspension_state`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum UpdateProcessDefinitionSuspensionStateError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`update_process_definition_suspension_state_by_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum UpdateProcessDefinitionSuspensionStateByIdError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`update_process_definition_suspension_state_by_key`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum UpdateProcessDefinitionSuspensionStateByKeyError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`update_process_definition_suspension_state_by_key_and_tenant_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum UpdateProcessDefinitionSuspensionStateByKeyAndTenantIdError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Deletes a process definition by id.
pub async fn delete_process_definition(configuration: &configuration::Configuration, id: &str, cascade: Option<bool>, skip_custom_listeners: Option<bool>, skip_io_mappings: Option<bool>) -> Result<(), Error<DeleteProcessDefinitionError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_query_cascade = cascade;
    let p_query_skip_custom_listeners = skip_custom_listeners;
    let p_query_skip_io_mappings = skip_io_mappings;

    let uri_str = format!("{}/process-definition/{id}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::DELETE, &uri_str);

    if let Some(ref param_value) = p_query_cascade {
        req_builder = req_builder.query(&[("cascade", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_skip_custom_listeners {
        req_builder = req_builder.query(&[("skipCustomListeners", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_skip_io_mappings {
        req_builder = req_builder.query(&[("skipIoMappings", &param_value.to_string())]);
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

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<DeleteProcessDefinitionError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Deletes process definitions by a given key which belong to no tenant id.
pub async fn delete_process_definitions_by_key(configuration: &configuration::Configuration, key: &str, cascade: Option<bool>, skip_custom_listeners: Option<bool>, skip_io_mappings: Option<bool>) -> Result<(), Error<DeleteProcessDefinitionsByKeyError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_query_cascade = cascade;
    let p_query_skip_custom_listeners = skip_custom_listeners;
    let p_query_skip_io_mappings = skip_io_mappings;

    let uri_str = format!("{}/process-definition/key/{key}", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?);
    let mut req_builder = configuration.client.request(reqwest::Method::DELETE, &uri_str);

    if let Some(ref param_value) = p_query_cascade {
        req_builder = req_builder.query(&[("cascade", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_skip_custom_listeners {
        req_builder = req_builder.query(&[("skipCustomListeners", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_skip_io_mappings {
        req_builder = req_builder.query(&[("skipIoMappings", &param_value.to_string())]);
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

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<DeleteProcessDefinitionsByKeyError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Deletes process definitions by a given key and which belong to a tenant id.
pub async fn delete_process_definitions_by_key_and_tenant_id(configuration: &configuration::Configuration, key: &str, tenant_id: &str, cascade: Option<bool>, skip_custom_listeners: Option<bool>, skip_io_mappings: Option<bool>) -> Result<(), Error<DeleteProcessDefinitionsByKeyAndTenantIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_path_tenant_id = tenant_id;
    let p_query_cascade = cascade;
    let p_query_skip_custom_listeners = skip_custom_listeners;
    let p_query_skip_io_mappings = skip_io_mappings;

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?, tenant_id=crate::apis::path_segment(p_path_tenant_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::DELETE, &uri_str);

    if let Some(ref param_value) = p_query_cascade {
        req_builder = req_builder.query(&[("cascade", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_skip_custom_listeners {
        req_builder = req_builder.query(&[("skipCustomListeners", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_skip_io_mappings {
        req_builder = req_builder.query(&[("skipIoMappings", &param_value.to_string())]);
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

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<DeleteProcessDefinitionsByKeyAndTenantIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves runtime statistics of a given process definition, grouped by activities. These statistics include the number of running activity instances, optionally the number of failed jobs and also optionally the number of incidents either grouped by incident types or for a specific incident type. **Note**: This does not include historic data.
pub async fn get_activity_statistics(configuration: &configuration::Configuration, id: &str, failed_jobs: Option<bool>, incidents: Option<bool>, incidents_for_type: Option<&str>) -> Result<Vec<models::ActivityStatisticsResultDto>, Error<GetActivityStatisticsError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_query_failed_jobs = failed_jobs;
    let p_query_incidents = incidents;
    let p_query_incidents_for_type = incidents_for_type;

    let uri_str = format!("{}/process-definition/{id}/statistics", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_failed_jobs {
        req_builder = req_builder.query(&[("failedJobs", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incidents {
        req_builder = req_builder.query(&[("incidents", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incidents_for_type {
        req_builder = req_builder.query(&[("incidentsForType", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::ActivityStatisticsResultDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::ActivityStatisticsResultDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetActivityStatisticsError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves runtime statistics of the latest version of the given process definition which belongs to no tenant, grouped by activities. These statistics include the number of running activity instances, optionally the number of failed jobs and also optionally the number of incidents either grouped by incident types or for a specific incident type. **Note**: This does not include historic data.
pub async fn get_activity_statistics_by_process_definition_key(configuration: &configuration::Configuration, key: &str, failed_jobs: Option<bool>, incidents: Option<bool>, incidents_for_type: Option<&str>) -> Result<Vec<models::ActivityStatisticsResultDto>, Error<GetActivityStatisticsByProcessDefinitionKeyError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_query_failed_jobs = failed_jobs;
    let p_query_incidents = incidents;
    let p_query_incidents_for_type = incidents_for_type;

    let uri_str = format!("{}/process-definition/key/{key}/statistics", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_failed_jobs {
        req_builder = req_builder.query(&[("failedJobs", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incidents {
        req_builder = req_builder.query(&[("incidents", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incidents_for_type {
        req_builder = req_builder.query(&[("incidentsForType", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::ActivityStatisticsResultDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::ActivityStatisticsResultDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetActivityStatisticsByProcessDefinitionKeyError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves runtime statistics of the latest version of the given process definition for a tenant, grouped by activities. These statistics include the number of running activity instances, optionally the number of failed jobs and also optionally the number of incidents either grouped by incident types or for a specific incident type. **Note**: This does not include historic data.
pub async fn get_activity_statistics_by_process_definition_key_and_tenant_id(configuration: &configuration::Configuration, key: &str, tenant_id: &str, failed_jobs: Option<bool>, incidents: Option<bool>, incidents_for_type: Option<&str>) -> Result<Vec<models::ActivityStatisticsResultDto>, Error<GetActivityStatisticsByProcessDefinitionKeyAndTenantIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_path_tenant_id = tenant_id;
    let p_query_failed_jobs = failed_jobs;
    let p_query_incidents = incidents;
    let p_query_incidents_for_type = incidents_for_type;

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}/statistics", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?, tenant_id=crate::apis::path_segment(p_path_tenant_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_failed_jobs {
        req_builder = req_builder.query(&[("failedJobs", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incidents {
        req_builder = req_builder.query(&[("incidents", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incidents_for_type {
        req_builder = req_builder.query(&[("incidentsForType", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::ActivityStatisticsResultDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::ActivityStatisticsResultDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetActivityStatisticsByProcessDefinitionKeyAndTenantIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the deployed form that can be referenced from a start event. For further information please refer to [User Guide](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#embedded-task-forms).
pub async fn get_deployed_start_form(configuration: &configuration::Configuration, id: &str) -> Result<String, Error<GetDeployedStartFormError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/process-definition/{id}/deployed-start-form", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
        Ok(resp.text().await?)
    } else {
        let content = resp.text().await?;
        let entity: Option<GetDeployedStartFormError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the deployed form that can be referenced from a start event. For further information please refer to [User Guide](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#embedded-task-forms).
pub async fn get_deployed_start_form_by_key(configuration: &configuration::Configuration, key: &str) -> Result<String, Error<GetDeployedStartFormByKeyError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;

    let uri_str = format!("{}/process-definition/key/{key}/deployed-start-form", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?);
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
        Ok(resp.text().await?)
    } else {
        let content = resp.text().await?;
        let entity: Option<GetDeployedStartFormByKeyError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the deployed form that can be referenced from a start event. For further information please refer to [User Guide](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#embedded-task-forms).
pub async fn get_deployed_start_form_by_key_and_tenant_id(configuration: &configuration::Configuration, key: &str, tenant_id: &str) -> Result<String, Error<GetDeployedStartFormByKeyAndTenantIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_path_tenant_id = tenant_id;

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}/deployed-start-form", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?, tenant_id=crate::apis::path_segment(p_path_tenant_id)?);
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
        Ok(resp.text().await?)
    } else {
        let content = resp.text().await?;
        let entity: Option<GetDeployedStartFormByKeyAndTenantIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the latest version of the process definition for tenant according to the `ProcessDefinition` interface in the engine.
pub async fn get_latest_process_definition_by_tenant_id(configuration: &configuration::Configuration, key: &str, tenant_id: &str) -> Result<models::ProcessDefinitionDto, Error<GetLatestProcessDefinitionByTenantIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_path_tenant_id = tenant_id;

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?, tenant_id=crate::apis::path_segment(p_path_tenant_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessDefinitionDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessDefinitionDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetLatestProcessDefinitionByTenantIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves a process definition according to the `ProcessDefinition` interface in the engine.
pub async fn get_process_definition(configuration: &configuration::Configuration, id: &str) -> Result<models::ProcessDefinitionDto, Error<GetProcessDefinitionError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/process-definition/{id}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessDefinitionDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessDefinitionDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetProcessDefinitionError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the BPMN 2.0 XML of a process definition.
pub async fn get_process_definition_bpmn20_xml(configuration: &configuration::Configuration, id: &str) -> Result<models::ProcessDefinitionDiagramDto, Error<GetProcessDefinitionBpmn20XmlError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/process-definition/{id}/xml", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessDefinitionDiagramDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessDefinitionDiagramDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetProcessDefinitionBpmn20XmlError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves latest version the BPMN 2.0 XML of a process definition.
pub async fn get_process_definition_bpmn20_xml_by_key(configuration: &configuration::Configuration, key: &str) -> Result<models::ProcessDefinitionDiagramDto, Error<GetProcessDefinitionBpmn20XmlByKeyError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;

    let uri_str = format!("{}/process-definition/key/{key}/xml", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessDefinitionDiagramDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessDefinitionDiagramDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetProcessDefinitionBpmn20XmlByKeyError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves latest version the BPMN 2.0 XML of a process definition. Returns the XML for the latest version of the process definition for tenant.
pub async fn get_process_definition_bpmn20_xml_by_key_and_tenant_id(configuration: &configuration::Configuration, key: &str, tenant_id: &str) -> Result<models::ProcessDefinitionDiagramDto, Error<GetProcessDefinitionBpmn20XmlByKeyAndTenantIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_path_tenant_id = tenant_id;

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}/xml", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?, tenant_id=crate::apis::path_segment(p_path_tenant_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessDefinitionDiagramDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessDefinitionDiagramDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetProcessDefinitionBpmn20XmlByKeyAndTenantIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the latest version of the process definition which belongs to no tenant according to the `ProcessDefinition` interface in the engine.
pub async fn get_process_definition_by_key(configuration: &configuration::Configuration, key: &str) -> Result<models::ProcessDefinitionDto, Error<GetProcessDefinitionByKeyError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;

    let uri_str = format!("{}/process-definition/key/{key}", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessDefinitionDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessDefinitionDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetProcessDefinitionByKeyError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the diagram of a process definition.  If the process definition's deployment contains an image resource with the same file name as the process definition, the deployed image will be returned by the Get Diagram endpoint. Example: `someProcess.bpmn` and `someProcess.png`. Supported file extentions for the image are: `svg`, `png`, `jpg`, and `gif`.
pub async fn get_process_definition_diagram(configuration: &configuration::Configuration, id: &str) -> Result<reqwest::Response, Error<GetProcessDefinitionDiagramError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/process-definition/{id}/diagram", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
        let entity: Option<GetProcessDefinitionDiagramError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the diagram for the latest version of the process definition which belongs to no tenant.  If the process definition's deployment contains an image resource with the same file name as the process definition, the deployed image will be returned by the Get Diagram endpoint. Example: `someProcess.bpmn` and `someProcess.png`. Supported file extentions for the image are: `svg`, `png`, `jpg`, and `gif`.
pub async fn get_process_definition_diagram_by_key(configuration: &configuration::Configuration, key: &str) -> Result<reqwest::Response, Error<GetProcessDefinitionDiagramByKeyError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;

    let uri_str = format!("{}/process-definition/key/{key}/diagram", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?);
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
        let entity: Option<GetProcessDefinitionDiagramByKeyError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the diagram for the latest version of the process definition for tenant.  If the process definition's deployment contains an image resource with the same file name as the process definition, the deployed image will be returned by the Get Diagram endpoint. Example: `someProcess.bpmn` and `someProcess.png`. Supported file extentions for the image are: `svg`, `png`, `jpg`, and `gif`.
pub async fn get_process_definition_diagram_by_key_and_tenant_id(configuration: &configuration::Configuration, key: &str, tenant_id: &str) -> Result<reqwest::Response, Error<GetProcessDefinitionDiagramByKeyAndTenantIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_path_tenant_id = tenant_id;

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}/diagram", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?, tenant_id=crate::apis::path_segment(p_path_tenant_id)?);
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
        let entity: Option<GetProcessDefinitionDiagramByKeyAndTenantIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves runtime statistics of the process engine, grouped by process definitions. These statistics include the number of running process instances, optionally the number of failed jobs and also optionally the number of incidents either grouped by incident types or for a specific incident type. **Note**: This does not include historic data.
pub async fn get_process_definition_statistics(configuration: &configuration::Configuration, failed_jobs: Option<bool>, incidents: Option<bool>, incidents_for_type: Option<&str>, root_incidents: Option<bool>) -> Result<Vec<models::ProcessDefinitionStatisticsResultDto>, Error<GetProcessDefinitionStatisticsError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_failed_jobs = failed_jobs;
    let p_query_incidents = incidents;
    let p_query_incidents_for_type = incidents_for_type;
    let p_query_root_incidents = root_incidents;

    let uri_str = format!("{}/process-definition/statistics", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_failed_jobs {
        req_builder = req_builder.query(&[("failedJobs", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incidents {
        req_builder = req_builder.query(&[("incidents", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_incidents_for_type {
        req_builder = req_builder.query(&[("incidentsForType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_root_incidents {
        req_builder = req_builder.query(&[("rootIncidents", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::ProcessDefinitionStatisticsResultDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::ProcessDefinitionStatisticsResultDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetProcessDefinitionStatisticsError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for process definitions that fulfill given parameters. Parameters may be the properties of  process definitions, such as the name, key or version. The size of the result set can be retrieved by using the [Get Definition Count](#tag/Process-Definition/operation/getProcessDefinitionsCount) method.
pub async fn get_process_definitions(configuration: &configuration::Configuration, process_definition_id: Option<&str>, process_definition_id_in: Option<&str>, name: Option<&str>, name_like: Option<&str>, deployment_id: Option<&str>, deployed_after: Option<chrono::DateTime<chrono::FixedOffset>>, deployed_at: Option<chrono::DateTime<chrono::FixedOffset>>, key: Option<&str>, keys_in: Option<&str>, key_like: Option<&str>, category: Option<&str>, category_like: Option<&str>, version: Option<i32>, latest_version: Option<bool>, resource_name: Option<&str>, resource_name_like: Option<&str>, startable_by: Option<&str>, active: Option<bool>, suspended: Option<bool>, incident_id: Option<&str>, incident_type: Option<&str>, incident_message: Option<&str>, incident_message_like: Option<&str>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, include_process_definitions_without_tenant_id: Option<bool>, version_tag: Option<&str>, version_tag_like: Option<&str>, without_version_tag: Option<bool>, startable_in_tasklist: Option<bool>, not_startable_in_tasklist: Option<bool>, startable_permission_check: Option<bool>, sort_by: Option<&str>, sort_order: Option<&str>, first_result: Option<i32>, max_results: Option<i32>) -> Result<Vec<models::ProcessDefinitionDto>, Error<GetProcessDefinitionsError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_process_definition_id = process_definition_id;
    let p_query_process_definition_id_in = process_definition_id_in;
    let p_query_name = name;
    let p_query_name_like = name_like;
    let p_query_deployment_id = deployment_id;
    let p_query_deployed_after = deployed_after;
    let p_query_deployed_at = deployed_at;
    let p_query_key = key;
    let p_query_keys_in = keys_in;
    let p_query_key_like = key_like;
    let p_query_category = category;
    let p_query_category_like = category_like;
    let p_query_version = version;
    let p_query_latest_version = latest_version;
    let p_query_resource_name = resource_name;
    let p_query_resource_name_like = resource_name_like;
    let p_query_startable_by = startable_by;
    let p_query_active = active;
    let p_query_suspended = suspended;
    let p_query_incident_id = incident_id;
    let p_query_incident_type = incident_type;
    let p_query_incident_message = incident_message;
    let p_query_incident_message_like = incident_message_like;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_include_process_definitions_without_tenant_id = include_process_definitions_without_tenant_id;
    let p_query_version_tag = version_tag;
    let p_query_version_tag_like = version_tag_like;
    let p_query_without_version_tag = without_version_tag;
    let p_query_startable_in_tasklist = startable_in_tasklist;
    let p_query_not_startable_in_tasklist = not_startable_in_tasklist;
    let p_query_startable_permission_check = startable_permission_check;
    let p_query_sort_by = sort_by;
    let p_query_sort_order = sort_order;
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;

    let uri_str = format!("{}/process-definition", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_id_in {
        req_builder = req_builder.query(&[("processDefinitionIdIn", &param_value.to_string())]);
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
    if let Some(ref param_value) = p_query_keys_in {
        req_builder = req_builder.query(&[("keysIn", &param_value.to_string())]);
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
    if let Some(ref param_value) = p_query_startable_by {
        req_builder = req_builder.query(&[("startableBy", &param_value.to_string())]);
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
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_include_process_definitions_without_tenant_id {
        req_builder = req_builder.query(&[("includeProcessDefinitionsWithoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_version_tag {
        req_builder = req_builder.query(&[("versionTag", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_version_tag_like {
        req_builder = req_builder.query(&[("versionTagLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_version_tag {
        req_builder = req_builder.query(&[("withoutVersionTag", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_startable_in_tasklist {
        req_builder = req_builder.query(&[("startableInTasklist", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_not_startable_in_tasklist {
        req_builder = req_builder.query(&[("notStartableInTasklist", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_startable_permission_check {
        req_builder = req_builder.query(&[("startablePermissionCheck", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::ProcessDefinitionDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::ProcessDefinitionDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetProcessDefinitionsError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Requests the number of process definitions that fulfill the query criteria. Takes the same filtering parameters as the [Get Definitions](#tag/Process-Definition/operation/getProcessDefinitions) method.
pub async fn get_process_definitions_count(configuration: &configuration::Configuration, process_definition_id: Option<&str>, process_definition_id_in: Option<&str>, name: Option<&str>, name_like: Option<&str>, deployment_id: Option<&str>, deployed_after: Option<chrono::DateTime<chrono::FixedOffset>>, deployed_at: Option<chrono::DateTime<chrono::FixedOffset>>, key: Option<&str>, keys_in: Option<&str>, key_like: Option<&str>, category: Option<&str>, category_like: Option<&str>, version: Option<i32>, latest_version: Option<bool>, resource_name: Option<&str>, resource_name_like: Option<&str>, startable_by: Option<&str>, active: Option<bool>, suspended: Option<bool>, incident_id: Option<&str>, incident_type: Option<&str>, incident_message: Option<&str>, incident_message_like: Option<&str>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, include_process_definitions_without_tenant_id: Option<bool>, version_tag: Option<&str>, version_tag_like: Option<&str>, without_version_tag: Option<bool>, startable_in_tasklist: Option<bool>, not_startable_in_tasklist: Option<bool>, startable_permission_check: Option<bool>) -> Result<models::CountResultDto, Error<GetProcessDefinitionsCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_process_definition_id = process_definition_id;
    let p_query_process_definition_id_in = process_definition_id_in;
    let p_query_name = name;
    let p_query_name_like = name_like;
    let p_query_deployment_id = deployment_id;
    let p_query_deployed_after = deployed_after;
    let p_query_deployed_at = deployed_at;
    let p_query_key = key;
    let p_query_keys_in = keys_in;
    let p_query_key_like = key_like;
    let p_query_category = category;
    let p_query_category_like = category_like;
    let p_query_version = version;
    let p_query_latest_version = latest_version;
    let p_query_resource_name = resource_name;
    let p_query_resource_name_like = resource_name_like;
    let p_query_startable_by = startable_by;
    let p_query_active = active;
    let p_query_suspended = suspended;
    let p_query_incident_id = incident_id;
    let p_query_incident_type = incident_type;
    let p_query_incident_message = incident_message;
    let p_query_incident_message_like = incident_message_like;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_include_process_definitions_without_tenant_id = include_process_definitions_without_tenant_id;
    let p_query_version_tag = version_tag;
    let p_query_version_tag_like = version_tag_like;
    let p_query_without_version_tag = without_version_tag;
    let p_query_startable_in_tasklist = startable_in_tasklist;
    let p_query_not_startable_in_tasklist = not_startable_in_tasklist;
    let p_query_startable_permission_check = startable_permission_check;

    let uri_str = format!("{}/process-definition/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_id_in {
        req_builder = req_builder.query(&[("processDefinitionIdIn", &param_value.to_string())]);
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
    if let Some(ref param_value) = p_query_keys_in {
        req_builder = req_builder.query(&[("keysIn", &param_value.to_string())]);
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
    if let Some(ref param_value) = p_query_startable_by {
        req_builder = req_builder.query(&[("startableBy", &param_value.to_string())]);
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
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_include_process_definitions_without_tenant_id {
        req_builder = req_builder.query(&[("includeProcessDefinitionsWithoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_version_tag {
        req_builder = req_builder.query(&[("versionTag", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_version_tag_like {
        req_builder = req_builder.query(&[("versionTagLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_version_tag {
        req_builder = req_builder.query(&[("withoutVersionTag", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_startable_in_tasklist {
        req_builder = req_builder.query(&[("startableInTasklist", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_not_startable_in_tasklist {
        req_builder = req_builder.query(&[("notStartableInTasklist", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_startable_permission_check {
        req_builder = req_builder.query(&[("startablePermissionCheck", &param_value.to_string())]);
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
        let entity: Option<GetProcessDefinitionsCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the rendered form for a process definition. This method can be used to get the HTML rendering of a [Generated Task Form](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#generated-task-forms).
pub async fn get_rendered_start_form(configuration: &configuration::Configuration, id: &str) -> Result<String, Error<GetRenderedStartFormError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/process-definition/{id}/rendered-form", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
        Ok(resp.text().await?)
    } else {
        let content = resp.text().await?;
        let entity: Option<GetRenderedStartFormError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves  the rendered form for the latest version of the process definition which belongs to no tenant. This method can be used to get the HTML rendering of a [Generated Task Form](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#generated-task-forms).
pub async fn get_rendered_start_form_by_key(configuration: &configuration::Configuration, key: &str) -> Result<String, Error<GetRenderedStartFormByKeyError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;

    let uri_str = format!("{}/process-definition/key/{key}/rendered-form", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?);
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
        Ok(resp.text().await?)
    } else {
        let content = resp.text().await?;
        let entity: Option<GetRenderedStartFormByKeyError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves  the rendered form for the latest version of the process definition for a tenant. This method can be used to get the HTML rendering of a [Generated Task Form](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#generated-task-forms).
pub async fn get_rendered_start_form_by_key_and_tenant_id(configuration: &configuration::Configuration, key: &str, tenant_id: &str) -> Result<String, Error<GetRenderedStartFormByKeyAndTenantIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_path_tenant_id = tenant_id;

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}/rendered-form", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?, tenant_id=crate::apis::path_segment(p_path_tenant_id)?);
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
        Ok(resp.text().await?)
    } else {
        let content = resp.text().await?;
        let entity: Option<GetRenderedStartFormByKeyAndTenantIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the key of the start form for a process definition. The form key corresponds to the `FormData#formKey` property in the engine.
pub async fn get_start_form(configuration: &configuration::Configuration, id: &str) -> Result<models::FormDto, Error<GetStartFormError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/process-definition/{id}/startForm", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::FormDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::FormDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetStartFormError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the key of the start form for the latest version of the process definition which belongs to no tenant. The form key corresponds to the `FormData#formKey` property in the engine.
pub async fn get_start_form_by_key(configuration: &configuration::Configuration, key: &str) -> Result<models::FormDto, Error<GetStartFormByKeyError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;

    let uri_str = format!("{}/process-definition/key/{key}/startForm", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::FormDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::FormDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetStartFormByKeyError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the key of the start form for the latest version of the process definition for a tenant. The form key corresponds to the `FormData#formKey` property in the engine.
pub async fn get_start_form_by_key_and_tenant_id(configuration: &configuration::Configuration, key: &str, tenant_id: &str) -> Result<models::FormDto, Error<GetStartFormByKeyAndTenantIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_path_tenant_id = tenant_id;

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}/startForm", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?, tenant_id=crate::apis::path_segment(p_path_tenant_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::FormDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::FormDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetStartFormByKeyAndTenantIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the start form variables for a process definition (only if they are defined via the  [Generated Task Form](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#generated-task-forms) approach). The start form variables take form data specified on the start event into account. If form fields are defined, the variable types and default values of the form fields are taken into account.
pub async fn get_start_form_variables(configuration: &configuration::Configuration, id: &str, variable_names: Option<&str>, deserialize_values: Option<bool>) -> Result<std::collections::HashMap<String, models::VariableValueDto>, Error<GetStartFormVariablesError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_query_variable_names = variable_names;
    let p_query_deserialize_values = deserialize_values;

    let uri_str = format!("{}/process-definition/{id}/form-variables", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_variable_names {
        req_builder = req_builder.query(&[("variableNames", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetStartFormVariablesError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the start form variables for the latest process definition which belongs to no tenant (only if they are defined via the  [Generated Task Form](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#generated-task-forms) approach). The start form variables take form data specified on the start event into account. If form fields are defined, the variable types and default values of the form fields are taken into account.
pub async fn get_start_form_variables_by_key(configuration: &configuration::Configuration, key: &str, variable_names: Option<&str>, deserialize_values: Option<bool>) -> Result<std::collections::HashMap<String, models::VariableValueDto>, Error<GetStartFormVariablesByKeyError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_query_variable_names = variable_names;
    let p_query_deserialize_values = deserialize_values;

    let uri_str = format!("{}/process-definition/key/{key}/form-variables", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_variable_names {
        req_builder = req_builder.query(&[("variableNames", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetStartFormVariablesByKeyError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the start form variables for the latest process definition for a tenant (only if they are defined via the  [Generated Task Form](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#generated-task-forms) approach). The start form variables take form data specified on the start event into account. If form fields are defined, the variable types and default values of the form fields are taken into account.
pub async fn get_start_form_variables_by_key_and_tenant_id(configuration: &configuration::Configuration, key: &str, tenant_id: &str, variable_names: Option<&str>, deserialize_values: Option<bool>) -> Result<std::collections::HashMap<String, models::VariableValueDto>, Error<GetStartFormVariablesByKeyAndTenantIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_path_tenant_id = tenant_id;
    let p_query_variable_names = variable_names;
    let p_query_deserialize_values = deserialize_values;

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}/form-variables", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?, tenant_id=crate::apis::path_segment(p_path_tenant_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_variable_names {
        req_builder = req_builder.query(&[("variableNames", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetStartFormVariablesByKeyAndTenantIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// For the given process, returns a list of called process definitions corresponding to the `CalledProcessDefinition` interface in the engine. The list contains all process definitions that are referenced statically by call activities in the given process. This endpoint does not resolve process definitions that are referenced with expressions. Each called process definition contains a list of call activity ids, which specifies the call activities that are calling that process. This endpoint does not resolve references to case definitions.
pub async fn get_static_called_process_definitions(configuration: &configuration::Configuration, id: &str) -> Result<Vec<models::CalledProcessDefinitionDto>, Error<GetStaticCalledProcessDefinitionsError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/process-definition/{id}/static-called-process-definitions", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::CalledProcessDefinitionDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::CalledProcessDefinitionDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetStaticCalledProcessDefinitionsError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Restarts process instances that were canceled or terminated synchronously. Can also restart completed process instances. It will create a new instance using the original instance information. To execute the restart asynchronously, use the [Restart Process Instance Async](#tag/Process-Definition/operation/restartProcessInstanceAsyncOperation) method.  For more information about the difference between synchronous and asynchronous execution, please refer to the related section of the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/process-instance-restart/#execution).
pub async fn restart_process_instance(configuration: &configuration::Configuration, id: &str, restart_process_instance_dto: Option<models::RestartProcessInstanceDto>) -> Result<(), Error<RestartProcessInstanceError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_restart_process_instance_dto = restart_process_instance_dto;

    let uri_str = format!("{}/process-definition/{id}/restart", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_restart_process_instance_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<RestartProcessInstanceError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Restarts process instances that were canceled or terminated asynchronously. Can also restart completed process instances. It will create a new instance using the original instance information. To execute the restart asynchronously, use the [Restart Process Instance](#tag/Process-Definition/operation/restartProcessInstance) method.  For more information about the difference between synchronous and asynchronous execution, please refer to the related section of the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/process-instance-restart/#execution).
pub async fn restart_process_instance_async_operation(configuration: &configuration::Configuration, id: &str, restart_process_instance_dto: Option<models::RestartProcessInstanceDto>) -> Result<models::BatchDto, Error<RestartProcessInstanceAsyncOperationError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_restart_process_instance_dto = restart_process_instance_dto;

    let uri_str = format!("{}/process-definition/{id}/restart-async", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_restart_process_instance_dto);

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
        let entity: Option<RestartProcessInstanceAsyncOperationError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Instantiates a given process definition. Process variables and business key may be supplied in the request body.
pub async fn start_process_instance(configuration: &configuration::Configuration, id: &str, start_process_instance_dto: Option<models::StartProcessInstanceDto>) -> Result<models::ProcessInstanceWithVariablesDto, Error<StartProcessInstanceError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_start_process_instance_dto = start_process_instance_dto;

    let uri_str = format!("{}/process-definition/{id}/start", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_start_process_instance_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessInstanceWithVariablesDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessInstanceWithVariablesDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<StartProcessInstanceError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Instantiates a given process definition, starts the latest version of the process definition which belongs to no tenant. Process variables and business key may be supplied in the request body.
pub async fn start_process_instance_by_key(configuration: &configuration::Configuration, key: &str, start_process_instance_dto: Option<models::StartProcessInstanceDto>) -> Result<models::ProcessInstanceWithVariablesDto, Error<StartProcessInstanceByKeyError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_body_start_process_instance_dto = start_process_instance_dto;

    let uri_str = format!("{}/process-definition/key/{key}/start", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_start_process_instance_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessInstanceWithVariablesDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessInstanceWithVariablesDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<StartProcessInstanceByKeyError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Instantiates a given process definition, starts the latest version of the process definition for tenant. Process variables and business key may be supplied in the request body.
pub async fn start_process_instance_by_key_and_tenant_id(configuration: &configuration::Configuration, key: &str, tenant_id: &str, start_process_instance_dto: Option<models::StartProcessInstanceDto>) -> Result<models::ProcessInstanceWithVariablesDto, Error<StartProcessInstanceByKeyAndTenantIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_path_tenant_id = tenant_id;
    let p_body_start_process_instance_dto = start_process_instance_dto;

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}/start", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?, tenant_id=crate::apis::path_segment(p_path_tenant_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_start_process_instance_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessInstanceWithVariablesDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessInstanceWithVariablesDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<StartProcessInstanceByKeyAndTenantIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Starts a process instance using a set of process variables and the business key. If the start event has Form Field Metadata defined, the process engine will perform backend validation for any form fields which have validators defined. See [Documentation on Generated Task Forms](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#generated-task-forms).
pub async fn submit_form(configuration: &configuration::Configuration, id: &str, start_process_instance_form_dto: Option<models::StartProcessInstanceFormDto>) -> Result<models::ProcessInstanceDto, Error<SubmitFormError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_start_process_instance_form_dto = start_process_instance_form_dto;

    let uri_str = format!("{}/process-definition/{id}/submit-form", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_start_process_instance_form_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessInstanceDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessInstanceDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<SubmitFormError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Starts the latest version of the process definition which belongs to no tenant using a set of process variables and the business key. If the start event has Form Field Metadata defined, the process engine will perform backend validation for any form fields which have validators defined. See [Documentation on Generated Task Forms](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#generated-task-forms).
pub async fn submit_form_by_key(configuration: &configuration::Configuration, key: &str, start_process_instance_form_dto: Option<models::StartProcessInstanceFormDto>) -> Result<models::ProcessInstanceDto, Error<SubmitFormByKeyError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_body_start_process_instance_form_dto = start_process_instance_form_dto;

    let uri_str = format!("{}/process-definition/key/{key}/submit-form", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_start_process_instance_form_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessInstanceDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessInstanceDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<SubmitFormByKeyError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Starts the latest version of the process definition for a tenant using a set of process variables and the business key. If the start event has Form Field Metadata defined, the process engine will perform backend validation for any form fields which have validators defined. See [Documentation on Generated Task Forms](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#generated-task-forms).
pub async fn submit_form_by_key_and_tenant_id(configuration: &configuration::Configuration, key: &str, tenant_id: &str, start_process_instance_form_dto: Option<models::StartProcessInstanceFormDto>) -> Result<models::ProcessInstanceDto, Error<SubmitFormByKeyAndTenantIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_path_tenant_id = tenant_id;
    let p_body_start_process_instance_form_dto = start_process_instance_form_dto;

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}/submit-form", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?, tenant_id=crate::apis::path_segment(p_path_tenant_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_start_process_instance_form_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessInstanceDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessInstanceDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<SubmitFormByKeyAndTenantIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Updates history time to live for process definition. The field is used within [History cleanup](https://docs.operaton.org/docs/documentation/user-guide/process-engine/history/history-cleanup). The value of the update is mandatory by default and does not allow `null` values. To enable them, please set the feature flag `enforceHistoryTimeToLive` to `false`. Read more in [Configuration Properties] (https://docs.operaton.org/docs/documentation/reference/deployment-descriptors/tags/process-engine#configuration-properties)
pub async fn update_history_time_to_live_by_process_definition_id(configuration: &configuration::Configuration, id: &str, history_time_to_live_dto: Option<models::HistoryTimeToLiveDto>) -> Result<(), Error<UpdateHistoryTimeToLiveByProcessDefinitionIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_history_time_to_live_dto = history_time_to_live_dto;

    let uri_str = format!("{}/process-definition/{id}/history-time-to-live", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
        let entity: Option<UpdateHistoryTimeToLiveByProcessDefinitionIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Updates history time to live for the latest version of the process definition which belongs to no tenant. The field is used within [History cleanup](https://docs.operaton.org/docs/documentation/user-guide/process-engine/history/history-cleanup). The value of the update is mandatory by default and does not allow `null` values. To enable them, please set the feature flag `enforceHistoryTimeToLive` to `false`. Read more in [Configuration Properties] (https://docs.operaton.org/docs/documentation/reference/deployment-descriptors/tags/process-engine#configuration-properties)
pub async fn update_history_time_to_live_by_process_definition_key(configuration: &configuration::Configuration, key: &str, history_time_to_live_dto: Option<models::HistoryTimeToLiveDto>) -> Result<(), Error<UpdateHistoryTimeToLiveByProcessDefinitionKeyError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_body_history_time_to_live_dto = history_time_to_live_dto;

    let uri_str = format!("{}/process-definition/key/{key}/history-time-to-live", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?);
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
        let entity: Option<UpdateHistoryTimeToLiveByProcessDefinitionKeyError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Updates history time to live for the latest version of the process definition for a tenant. The field is used within [History cleanup](https://docs.operaton.org/docs/documentation/user-guide/process-engine/history/history-cleanup).
pub async fn update_history_time_to_live_by_process_definition_key_and_tenant_id(configuration: &configuration::Configuration, key: &str, tenant_id: &str, history_time_to_live_dto: Option<models::HistoryTimeToLiveDto>) -> Result<(), Error<UpdateHistoryTimeToLiveByProcessDefinitionKeyAndTenantIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_path_tenant_id = tenant_id;
    let p_body_history_time_to_live_dto = history_time_to_live_dto;

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}/history-time-to-live", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?, tenant_id=crate::apis::path_segment(p_path_tenant_id)?);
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
        let entity: Option<UpdateHistoryTimeToLiveByProcessDefinitionKeyAndTenantIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Activates or suspends process definitions with the given process definition key.
pub async fn update_process_definition_suspension_state(configuration: &configuration::Configuration, process_definition_suspension_state_dto: Option<models::ProcessDefinitionSuspensionStateDto>) -> Result<(), Error<UpdateProcessDefinitionSuspensionStateError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_body_process_definition_suspension_state_dto = process_definition_suspension_state_dto;

    let uri_str = format!("{}/process-definition/suspended", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_process_definition_suspension_state_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<UpdateProcessDefinitionSuspensionStateError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Activates or suspends a given process definition by id.
pub async fn update_process_definition_suspension_state_by_id(configuration: &configuration::Configuration, id: &str, process_definition_suspension_state_dto: Option<models::ProcessDefinitionSuspensionStateDto>) -> Result<(), Error<UpdateProcessDefinitionSuspensionStateByIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_process_definition_suspension_state_dto = process_definition_suspension_state_dto;

    let uri_str = format!("{}/process-definition/{id}/suspended", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_process_definition_suspension_state_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<UpdateProcessDefinitionSuspensionStateByIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Activates or suspends a given process definition by latest version of process definition key which belongs to no tenant.
pub async fn update_process_definition_suspension_state_by_key(configuration: &configuration::Configuration, key: &str, process_definition_suspension_state_dto: Option<models::ProcessDefinitionSuspensionStateDto>) -> Result<(), Error<UpdateProcessDefinitionSuspensionStateByKeyError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_body_process_definition_suspension_state_dto = process_definition_suspension_state_dto;

    let uri_str = format!("{}/process-definition/key/{key}/suspended", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_process_definition_suspension_state_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<UpdateProcessDefinitionSuspensionStateByKeyError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Activates or suspends a given process definition by the latest version of the process definition for tenant.
pub async fn update_process_definition_suspension_state_by_key_and_tenant_id(configuration: &configuration::Configuration, key: &str, tenant_id: &str, process_definition_suspension_state_dto: Option<models::ProcessDefinitionSuspensionStateDto>) -> Result<(), Error<UpdateProcessDefinitionSuspensionStateByKeyAndTenantIdError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_key = key;
    let p_path_tenant_id = tenant_id;
    let p_body_process_definition_suspension_state_dto = process_definition_suspension_state_dto;

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}/suspended", configuration.base_path.trim_end_matches('/'), key=crate::apis::path_segment(p_path_key)?, tenant_id=crate::apis::path_segment(p_path_tenant_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_process_definition_suspension_state_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<UpdateProcessDefinitionSuspensionStateByKeyAndTenantIdError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

