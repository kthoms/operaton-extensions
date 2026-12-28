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

/// struct for passing parameters to the method [`delete_process_definition`]
#[derive(Clone, Debug)]
pub struct DeleteProcessDefinitionParams {
    /// The id of the process definition to be deleted.
    pub id: String,
    /// `true`, if all process instances, historic process instances and jobs for this process definition should be deleted.
    pub cascade: Option<bool>,
    /// `true`, if only the built-in ExecutionListeners should be notified with the end event.
    pub skip_custom_listeners: Option<bool>,
    /// A boolean value to control whether input/output mappings should be executed during deletion. `true`, if input/output mappings should not be invoked.
    pub skip_io_mappings: Option<bool>
}

impl DeleteProcessDefinitionParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, cascade: None, skip_custom_listeners: None, skip_io_mappings: None }
    }
}

/// struct for passing parameters to the method [`delete_process_definitions_by_key`]
#[derive(Clone, Debug)]
pub struct DeleteProcessDefinitionsByKeyParams {
    /// The key of the process definitions to be deleted.
    pub key: String,
    /// `true`, if all process instances, historic process instances and jobs for this process definition should be deleted.
    pub cascade: Option<bool>,
    /// `true`, if only the built-in ExecutionListeners should be notified with the end event.
    pub skip_custom_listeners: Option<bool>,
    /// A boolean value to control whether input/output mappings should be executed during deletion. `true`, if input/output mappings should not be invoked.
    pub skip_io_mappings: Option<bool>
}

impl DeleteProcessDefinitionsByKeyParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String) -> Self {
        Self { key, cascade: None, skip_custom_listeners: None, skip_io_mappings: None }
    }
}

/// struct for passing parameters to the method [`delete_process_definitions_by_key_and_tenant_id`]
#[derive(Clone, Debug)]
pub struct DeleteProcessDefinitionsByKeyAndTenantIdParams {
    /// The key of the process definitions to be deleted.
    pub key: String,
    /// The id of the tenant the process definitions belong to.
    pub tenant_id: String,
    /// `true`, if all process instances, historic process instances and jobs for this process definition should be deleted.
    pub cascade: Option<bool>,
    /// `true`, if only the built-in ExecutionListeners should be notified with the end event.
    pub skip_custom_listeners: Option<bool>,
    /// A boolean value to control whether input/output mappings should be executed during deletion. `true`, if input/output mappings should not be invoked.
    pub skip_io_mappings: Option<bool>
}

impl DeleteProcessDefinitionsByKeyAndTenantIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String, tenant_id: String) -> Self {
        Self { key, tenant_id, cascade: None, skip_custom_listeners: None, skip_io_mappings: None }
    }
}

/// struct for passing parameters to the method [`get_activity_statistics`]
#[derive(Clone, Debug)]
pub struct GetActivityStatisticsParams {
    /// The id of the process definition.
    pub id: String,
    /// Whether to include the number of failed jobs in the result or not. Valid values are `true` or `false`.
    pub failed_jobs: Option<bool>,
    /// Valid values for this property are `true` or `false`. If this property has been set to `true` the result will include the corresponding number of incidents for each occurred incident type. If it is set to `false`, the incidents will not be included in the result. Cannot be used in combination with `incidentsForType`.
    pub incidents: Option<bool>,
    /// If this property has been set with any incident type (i.e., a string value) the result will only include the number of incidents for the assigned incident type. Cannot be used in combination with `incidents`. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/incidents/#incident-types) for a list of incident types.
    pub incidents_for_type: Option<String>
}

impl GetActivityStatisticsParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, failed_jobs: None, incidents: None, incidents_for_type: None }
    }
}

/// struct for passing parameters to the method [`get_activity_statistics_by_process_definition_key`]
#[derive(Clone, Debug)]
pub struct GetActivityStatisticsByProcessDefinitionKeyParams {
    /// The key of the process definition (the latest version thereof) to be retrieved.
    pub key: String,
    /// Whether to include the number of failed jobs in the result or not. Valid values are `true` or `false`.
    pub failed_jobs: Option<bool>,
    /// Valid values for this property are `true` or `false`. If this property has been set to `true` the result will include the corresponding number of incidents for each occurred incident type. If it is set to `false`, the incidents will not be included in the result. Cannot be used in combination with `incidentsForType`.
    pub incidents: Option<bool>,
    /// If this property has been set with any incident type (i.e., a string value) the result will only include the number of incidents for the assigned incident type. Cannot be used in combination with `incidents`. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/incidents/#incident-types) for a list of incident types.
    pub incidents_for_type: Option<String>
}

impl GetActivityStatisticsByProcessDefinitionKeyParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String) -> Self {
        Self { key, failed_jobs: None, incidents: None, incidents_for_type: None }
    }
}

/// struct for passing parameters to the method [`get_activity_statistics_by_process_definition_key_and_tenant_id`]
#[derive(Clone, Debug)]
pub struct GetActivityStatisticsByProcessDefinitionKeyAndTenantIdParams {
    /// The key of the process definition (the latest version thereof) to be retrieved.
    pub key: String,
    /// The id of the tenant the process definition belongs to.
    pub tenant_id: String,
    /// Whether to include the number of failed jobs in the result or not. Valid values are `true` or `false`.
    pub failed_jobs: Option<bool>,
    /// Valid values for this property are `true` or `false`. If this property has been set to `true` the result will include the corresponding number of incidents for each occurred incident type. If it is set to `false`, the incidents will not be included in the result. Cannot be used in combination with `incidentsForType`.
    pub incidents: Option<bool>,
    /// If this property has been set with any incident type (i.e., a string value) the result will only include the number of incidents for the assigned incident type. Cannot be used in combination with `incidents`. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/incidents/#incident-types) for a list of incident types.
    pub incidents_for_type: Option<String>
}

impl GetActivityStatisticsByProcessDefinitionKeyAndTenantIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String, tenant_id: String) -> Self {
        Self { key, tenant_id, failed_jobs: None, incidents: None, incidents_for_type: None }
    }
}

/// struct for passing parameters to the method [`get_deployed_start_form`]
#[derive(Clone, Debug)]
pub struct GetDeployedStartFormParams {
    /// The id of the process definition to get the deployed start form for.
    pub id: String
}

impl GetDeployedStartFormParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_deployed_start_form_by_key`]
#[derive(Clone, Debug)]
pub struct GetDeployedStartFormByKeyParams {
    /// The key of the process definition (the latest version thereof) to be retrieved.
    pub key: String
}

impl GetDeployedStartFormByKeyParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String) -> Self {
        Self { key }
    }
}

/// struct for passing parameters to the method [`get_deployed_start_form_by_key_and_tenant_id`]
#[derive(Clone, Debug)]
pub struct GetDeployedStartFormByKeyAndTenantIdParams {
    /// The key of the process definition (the latest version thereof) to be retrieved.
    pub key: String,
    /// The id of the tenant the process definitions belong to.
    pub tenant_id: String
}

impl GetDeployedStartFormByKeyAndTenantIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String, tenant_id: String) -> Self {
        Self { key, tenant_id }
    }
}

/// struct for passing parameters to the method [`get_latest_process_definition_by_tenant_id`]
#[derive(Clone, Debug)]
pub struct GetLatestProcessDefinitionByTenantIdParams {
    /// The key of the process definition (the latest version thereof) to be retrieved.
    pub key: String,
    /// The id of the tenant the process definition belongs to.
    pub tenant_id: String
}

impl GetLatestProcessDefinitionByTenantIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String, tenant_id: String) -> Self {
        Self { key, tenant_id }
    }
}

/// struct for passing parameters to the method [`get_process_definition`]
#[derive(Clone, Debug)]
pub struct GetProcessDefinitionParams {
    /// The id of the process definition to be retrieved.
    pub id: String
}

impl GetProcessDefinitionParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_process_definition_bpmn20_xml`]
#[derive(Clone, Debug)]
pub struct GetProcessDefinitionBpmn20XmlParams {
    /// The id of the process definition.
    pub id: String
}

impl GetProcessDefinitionBpmn20XmlParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_process_definition_bpmn20_xml_by_key`]
#[derive(Clone, Debug)]
pub struct GetProcessDefinitionBpmn20XmlByKeyParams {
    /// The key of the process definition (the latest version thereof) whose XML should be retrieved.
    pub key: String
}

impl GetProcessDefinitionBpmn20XmlByKeyParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String) -> Self {
        Self { key }
    }
}

/// struct for passing parameters to the method [`get_process_definition_bpmn20_xml_by_key_and_tenant_id`]
#[derive(Clone, Debug)]
pub struct GetProcessDefinitionBpmn20XmlByKeyAndTenantIdParams {
    /// The key of the process definition (the latest version thereof) whose XML should be retrieved.
    pub key: String,
    /// The id of the tenant the process definition belongs to.
    pub tenant_id: String
}

impl GetProcessDefinitionBpmn20XmlByKeyAndTenantIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String, tenant_id: String) -> Self {
        Self { key, tenant_id }
    }
}

/// struct for passing parameters to the method [`get_process_definition_by_key`]
#[derive(Clone, Debug)]
pub struct GetProcessDefinitionByKeyParams {
    /// The key of the process definition (the latest version thereof) to be retrieved.
    pub key: String
}

impl GetProcessDefinitionByKeyParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String) -> Self {
        Self { key }
    }
}

/// struct for passing parameters to the method [`get_process_definition_diagram`]
#[derive(Clone, Debug)]
pub struct GetProcessDefinitionDiagramParams {
    /// The id of the process definition.
    pub id: String
}

impl GetProcessDefinitionDiagramParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_process_definition_diagram_by_key`]
#[derive(Clone, Debug)]
pub struct GetProcessDefinitionDiagramByKeyParams {
    /// The key of the process definition.
    pub key: String
}

impl GetProcessDefinitionDiagramByKeyParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String) -> Self {
        Self { key }
    }
}

/// struct for passing parameters to the method [`get_process_definition_diagram_by_key_and_tenant_id`]
#[derive(Clone, Debug)]
pub struct GetProcessDefinitionDiagramByKeyAndTenantIdParams {
    /// The key of the process definition.
    pub key: String,
    /// The id of the tenant the process definition belongs to.
    pub tenant_id: String
}

impl GetProcessDefinitionDiagramByKeyAndTenantIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String, tenant_id: String) -> Self {
        Self { key, tenant_id }
    }
}

/// struct for passing parameters to the method [`get_process_definition_statistics`]
#[derive(Clone, Debug, Default)]
pub struct GetProcessDefinitionStatisticsParams {
    /// Whether to include the number of failed jobs in the result or not. Valid values are `true` or `false`.
    pub failed_jobs: Option<bool>,
    /// Valid values for this property are `true` or `false`. If this property has been set to `true` the result will include the corresponding number of incidents for each occurred incident type. If it is set to `false`, the incidents will not be included in the result. Cannot be used in combination with `incidentsForType`.
    pub incidents: Option<bool>,
    /// If this property has been set with any incident type (i.e., a string value) the result will only include the number of incidents for the assigned incident type. Cannot be used in combination with `incidents`. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/incidents/#incident-types) for a list of incident types.
    pub incidents_for_type: Option<String>,
    /// Valid values for this property are `true` or `false`. If this property has been set to `true` the result will include the corresponding number of root incidents for each occurred incident type. If it is set to `false`, the incidents will not be included in the result. Cannot be used in combination with `incidentsForType` or `incidents`.
    pub root_incidents: Option<bool>
}

/// struct for passing parameters to the method [`get_process_definitions`]
#[derive(Clone, Debug, Default)]
pub struct GetProcessDefinitionsParams {
    /// Filter by process definition id.
    pub process_definition_id: Option<String>,
    /// Filter by a comma-separated list of process definition ids.
    pub process_definition_id_in: Option<String>,
    /// Filter by process definition name.
    pub name: Option<String>,
    /// Filter by process definition names that the parameter is a substring of.
    pub name_like: Option<String>,
    /// Filter by the deployment the id belongs to.
    pub deployment_id: Option<String>,
    /// Filter by the deploy time of the deployment the process definition belongs to. Only selects process definitions that have been deployed after (exclusive) a specific time. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.546+0200`.
    pub deployed_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Filter by the deploy time of the deployment the process definition belongs to. Only selects process definitions that have been deployed at a specific time (exact match). By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.546+0200`.
    pub deployed_at: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Filter by process definition key, i.e., the id in the BPMN 2.0 XML. Exact match.
    pub key: Option<String>,
    /// Filter by a comma-separated list of process definition keys.
    pub keys_in: Option<String>,
    /// Filter by process definition keys that the parameter is a substring of.
    pub key_like: Option<String>,
    /// Filter by process definition category. Exact match.
    pub category: Option<String>,
    /// Filter by process definition categories that the parameter is a substring of.
    pub category_like: Option<String>,
    /// Filter by process definition version.
    pub version: Option<i32>,
    /// Only include those process definitions that are latest versions. Value may only be `true`, as `false` is the default behavior.
    pub latest_version: Option<bool>,
    /// Filter by the name of the process definition resource. Exact match.
    pub resource_name: Option<String>,
    /// Filter by names of those process definition resources that the parameter is a substring of.
    pub resource_name_like: Option<String>,
    /// Filter by a user name who is allowed to start the process.
    pub startable_by: Option<String>,
    /// Only include active process definitions. Value may only be `true`, as `false` is the default behavior.
    pub active: Option<bool>,
    /// Only include suspended process definitions. Value may only be `true`, as `false` is the default behavior.
    pub suspended: Option<bool>,
    /// Filter by the incident id.
    pub incident_id: Option<String>,
    /// Filter by the incident type. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/incidents/#incident-types) for a list of incident types.
    pub incident_type: Option<String>,
    /// Filter by the incident message. Exact match.
    pub incident_message: Option<String>,
    /// Filter by the incident message that the parameter is a substring of.
    pub incident_message_like: Option<String>,
    /// Filter by a comma-separated list of tenant ids. A process definition must have one of the given tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include process definitions which belong to no tenant. Value may only be true, as false is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Include process definitions which belong to no tenant. Can be used in combination with `tenantIdIn`. Value may only be `true`, as `false` is the default behavior.
    pub include_process_definitions_without_tenant_id: Option<bool>,
    /// Filter by the version tag.
    pub version_tag: Option<String>,
    /// Filter by the version tag that the parameter is a substring of.
    pub version_tag_like: Option<String>,
    /// Only include process definitions without a `versionTag`.
    pub without_version_tag: Option<bool>,
    /// Filter by process definitions which are startable in Tasklist..
    pub startable_in_tasklist: Option<bool>,
    /// Filter by process definitions which are not startable in Tasklist.
    pub not_startable_in_tasklist: Option<bool>,
    /// Filter by process definitions which the user is allowed to start in Tasklist. If the user doesn't have these permissions the result will be empty list. The permissions are: * `CREATE` permission for all Process instances * `CREATE_INSTANCE` and `READ` permission on Process definition level
    pub startable_permission_check: Option<bool>,
    /// Sort the results lexicographically by a given criterion. Must be used in conjunction with the sortOrder parameter.
    pub sort_by: Option<String>,
    /// Sort the results in a given order. Values may be asc for ascending order or desc for descending order. Must be used in conjunction with the sortBy parameter.
    pub sort_order: Option<String>,
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>
}

/// struct for passing parameters to the method [`get_process_definitions_count`]
#[derive(Clone, Debug, Default)]
pub struct GetProcessDefinitionsCountParams {
    /// Filter by process definition id.
    pub process_definition_id: Option<String>,
    /// Filter by a comma-separated list of process definition ids.
    pub process_definition_id_in: Option<String>,
    /// Filter by process definition name.
    pub name: Option<String>,
    /// Filter by process definition names that the parameter is a substring of.
    pub name_like: Option<String>,
    /// Filter by the deployment the id belongs to.
    pub deployment_id: Option<String>,
    /// Filter by the deploy time of the deployment the process definition belongs to. Only selects process definitions that have been deployed after (exclusive) a specific time. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.546+0200`.
    pub deployed_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Filter by the deploy time of the deployment the process definition belongs to. Only selects process definitions that have been deployed at a specific time (exact match). By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.546+0200`.
    pub deployed_at: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Filter by process definition key, i.e., the id in the BPMN 2.0 XML. Exact match.
    pub key: Option<String>,
    /// Filter by a comma-separated list of process definition keys.
    pub keys_in: Option<String>,
    /// Filter by process definition keys that the parameter is a substring of.
    pub key_like: Option<String>,
    /// Filter by process definition category. Exact match.
    pub category: Option<String>,
    /// Filter by process definition categories that the parameter is a substring of.
    pub category_like: Option<String>,
    /// Filter by process definition version.
    pub version: Option<i32>,
    /// Only include those process definitions that are latest versions. Value may only be `true`, as `false` is the default behavior.
    pub latest_version: Option<bool>,
    /// Filter by the name of the process definition resource. Exact match.
    pub resource_name: Option<String>,
    /// Filter by names of those process definition resources that the parameter is a substring of.
    pub resource_name_like: Option<String>,
    /// Filter by a user name who is allowed to start the process.
    pub startable_by: Option<String>,
    /// Only include active process definitions. Value may only be `true`, as `false` is the default behavior.
    pub active: Option<bool>,
    /// Only include suspended process definitions. Value may only be `true`, as `false` is the default behavior.
    pub suspended: Option<bool>,
    /// Filter by the incident id.
    pub incident_id: Option<String>,
    /// Filter by the incident type. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/incidents/#incident-types) for a list of incident types.
    pub incident_type: Option<String>,
    /// Filter by the incident message. Exact match.
    pub incident_message: Option<String>,
    /// Filter by the incident message that the parameter is a substring of.
    pub incident_message_like: Option<String>,
    /// Filter by a comma-separated list of tenant ids. A process definition must have one of the given tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include process definitions which belong to no tenant. Value may only be true, as false is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Include process definitions which belong to no tenant. Can be used in combination with `tenantIdIn`. Value may only be `true`, as `false` is the default behavior.
    pub include_process_definitions_without_tenant_id: Option<bool>,
    /// Filter by the version tag.
    pub version_tag: Option<String>,
    /// Filter by the version tag that the parameter is a substring of.
    pub version_tag_like: Option<String>,
    /// Only include process definitions without a `versionTag`.
    pub without_version_tag: Option<bool>,
    /// Filter by process definitions which are startable in Tasklist..
    pub startable_in_tasklist: Option<bool>,
    /// Filter by process definitions which are not startable in Tasklist.
    pub not_startable_in_tasklist: Option<bool>,
    /// Filter by process definitions which the user is allowed to start in Tasklist. If the user doesn't have these permissions the result will be empty list. The permissions are: * `CREATE` permission for all Process instances * `CREATE_INSTANCE` and `READ` permission on Process definition level
    pub startable_permission_check: Option<bool>
}

/// struct for passing parameters to the method [`get_rendered_start_form`]
#[derive(Clone, Debug)]
pub struct GetRenderedStartFormParams {
    /// The id of the process definition to get the rendered start form for.
    pub id: String
}

impl GetRenderedStartFormParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_rendered_start_form_by_key`]
#[derive(Clone, Debug)]
pub struct GetRenderedStartFormByKeyParams {
    /// The key of the process definition (the latest version thereof) to be retrieved.
    pub key: String
}

impl GetRenderedStartFormByKeyParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String) -> Self {
        Self { key }
    }
}

/// struct for passing parameters to the method [`get_rendered_start_form_by_key_and_tenant_id`]
#[derive(Clone, Debug)]
pub struct GetRenderedStartFormByKeyAndTenantIdParams {
    /// The key of the process definition (the latest version thereof) to be retrieved.
    pub key: String,
    /// The id of the tenant the process definition belongs to.
    pub tenant_id: String
}

impl GetRenderedStartFormByKeyAndTenantIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String, tenant_id: String) -> Self {
        Self { key, tenant_id }
    }
}

/// struct for passing parameters to the method [`get_start_form`]
#[derive(Clone, Debug)]
pub struct GetStartFormParams {
    /// The id of the process definition to get the start form key for.
    pub id: String
}

impl GetStartFormParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_start_form_by_key`]
#[derive(Clone, Debug)]
pub struct GetStartFormByKeyParams {
    /// The key of the process definition (the latest version thereof) for which the form key is to be retrieved.
    pub key: String
}

impl GetStartFormByKeyParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String) -> Self {
        Self { key }
    }
}

/// struct for passing parameters to the method [`get_start_form_by_key_and_tenant_id`]
#[derive(Clone, Debug)]
pub struct GetStartFormByKeyAndTenantIdParams {
    /// The key of the process definition (the latest version thereof) for which the form key is to be retrieved.
    pub key: String,
    /// The id of the tenant the process definition belongs to.
    pub tenant_id: String
}

impl GetStartFormByKeyAndTenantIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String, tenant_id: String) -> Self {
        Self { key, tenant_id }
    }
}

/// struct for passing parameters to the method [`get_start_form_variables`]
#[derive(Clone, Debug)]
pub struct GetStartFormVariablesParams {
    /// The id of the process definition to retrieve the variables for.
    pub id: String,
    /// A comma-separated list of variable names. Allows restricting the list of requested variables to the variable names in the list. It is best practice to restrict the list of variables to the variables actually required by the form in order to minimize fetching of data. If the query parameter is ommitted all variables are fetched. If the query parameter contains non-existent variable names, the variable names are ignored.
    pub variable_names: Option<String>,
    /// Determines whether serializable variable values (typically variables that store custom Java objects) should be deserialized on server side (default true).  If set to true, a serializable variable will be deserialized on server side and transformed to JSON using [Jackson's](https://github.com/FasterXML/jackson) POJO/bean property introspection feature. Note that this requires the Java classes of the variable value to be on the REST API's classpath.  If set to false, a serializable variable will be returned in its serialized format. For example, a variable that is serialized as XML will be returned as a JSON string containing XML.  **Note**: While true is the default value for reasons of backward compatibility, we recommend setting this parameter to false when developing web applications that are independent of the Java process applications deployed to the engine.
    pub deserialize_values: Option<bool>
}

impl GetStartFormVariablesParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, variable_names: None, deserialize_values: None }
    }
}

/// struct for passing parameters to the method [`get_start_form_variables_by_key`]
#[derive(Clone, Debug)]
pub struct GetStartFormVariablesByKeyParams {
    /// The key of the process definition (the latest version thereof) to be retrieved.
    pub key: String,
    /// A comma-separated list of variable names. Allows restricting the list of requested variables to the variable names in the list. It is best practice to restrict the list of variables to the variables actually required by the form in order to minimize fetching of data. If the query parameter is ommitted all variables are fetched. If the query parameter contains non-existent variable names, the variable names are ignored.
    pub variable_names: Option<String>,
    /// Determines whether serializable variable values (typically variables that store custom Java objects) should be deserialized on server side (default true).  If set to true, a serializable variable will be deserialized on server side and transformed to JSON using [Jackson's](https://github.com/FasterXML/jackson) POJO/bean property introspection feature. Note that this requires the Java classes of the variable value to be on the REST API's classpath.  If set to false, a serializable variable will be returned in its serialized format. For example, a variable that is serialized as XML will be returned as a JSON string containing XML.  **Note**: While true is the default value for reasons of backward compatibility, we recommend setting this parameter to false when developing web applications that are independent of the Java process applications deployed to the engine.
    pub deserialize_values: Option<bool>
}

impl GetStartFormVariablesByKeyParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String) -> Self {
        Self { key, variable_names: None, deserialize_values: None }
    }
}

/// struct for passing parameters to the method [`get_start_form_variables_by_key_and_tenant_id`]
#[derive(Clone, Debug)]
pub struct GetStartFormVariablesByKeyAndTenantIdParams {
    /// The key of the process definition (the latest version thereof) to be retrieved.
    pub key: String,
    /// The id of the tenant the process definition belongs to.
    pub tenant_id: String,
    /// A comma-separated list of variable names. Allows restricting the list of requested variables to the variable names in the list. It is best practice to restrict the list of variables to the variables actually required by the form in order to minimize fetching of data. If the query parameter is ommitted all variables are fetched. If the query parameter contains non-existent variable names, the variable names are ignored.
    pub variable_names: Option<String>,
    /// Determines whether serializable variable values (typically variables that store custom Java objects) should be deserialized on server side (default true).  If set to true, a serializable variable will be deserialized on server side and transformed to JSON using [Jackson's](https://github.com/FasterXML/jackson) POJO/bean property introspection feature. Note that this requires the Java classes of the variable value to be on the REST API's classpath.  If set to false, a serializable variable will be returned in its serialized format. For example, a variable that is serialized as XML will be returned as a JSON string containing XML.  **Note**: While true is the default value for reasons of backward compatibility, we recommend setting this parameter to false when developing web applications that are independent of the Java process applications deployed to the engine.
    pub deserialize_values: Option<bool>
}

impl GetStartFormVariablesByKeyAndTenantIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String, tenant_id: String) -> Self {
        Self { key, tenant_id, variable_names: None, deserialize_values: None }
    }
}

/// struct for passing parameters to the method [`get_static_called_process_definitions`]
#[derive(Clone, Debug)]
pub struct GetStaticCalledProcessDefinitionsParams {
    /// The id of the process definition.
    pub id: String
}

impl GetStaticCalledProcessDefinitionsParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`restart_process_instance`]
#[derive(Clone, Debug)]
pub struct RestartProcessInstanceParams {
    /// The id of the process definition of the process instances to restart.
    pub id: String,
    pub restart_process_instance_dto: Option<models::RestartProcessInstanceDto>
}

impl RestartProcessInstanceParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, restart_process_instance_dto: None }
    }
}

/// struct for passing parameters to the method [`restart_process_instance_async_operation`]
#[derive(Clone, Debug)]
pub struct RestartProcessInstanceAsyncOperationParams {
    /// The id of the process definition of the process instances to restart.
    pub id: String,
    pub restart_process_instance_dto: Option<models::RestartProcessInstanceDto>
}

impl RestartProcessInstanceAsyncOperationParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, restart_process_instance_dto: None }
    }
}

/// struct for passing parameters to the method [`start_process_instance`]
#[derive(Clone, Debug)]
pub struct StartProcessInstanceParams {
    /// The id of the process definition to be retrieved.
    pub id: String,
    pub start_process_instance_dto: Option<models::StartProcessInstanceDto>
}

impl StartProcessInstanceParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, start_process_instance_dto: None }
    }
}

/// struct for passing parameters to the method [`start_process_instance_by_key`]
#[derive(Clone, Debug)]
pub struct StartProcessInstanceByKeyParams {
    /// The key of the process definition (the latest version thereof) to be retrieved.
    pub key: String,
    pub start_process_instance_dto: Option<models::StartProcessInstanceDto>
}

impl StartProcessInstanceByKeyParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String) -> Self {
        Self { key, start_process_instance_dto: None }
    }
}

/// struct for passing parameters to the method [`start_process_instance_by_key_and_tenant_id`]
#[derive(Clone, Debug)]
pub struct StartProcessInstanceByKeyAndTenantIdParams {
    /// The key of the process definition (the latest version thereof) to be retrieved.
    pub key: String,
    /// The id of the tenant the process definition belongs to.
    pub tenant_id: String,
    pub start_process_instance_dto: Option<models::StartProcessInstanceDto>
}

impl StartProcessInstanceByKeyAndTenantIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String, tenant_id: String) -> Self {
        Self { key, tenant_id, start_process_instance_dto: None }
    }
}

/// struct for passing parameters to the method [`submit_form`]
#[derive(Clone, Debug)]
pub struct SubmitFormParams {
    /// The id of the process definition to submit the form for.
    pub id: String,
    pub start_process_instance_form_dto: Option<models::StartProcessInstanceFormDto>
}

impl SubmitFormParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, start_process_instance_form_dto: None }
    }
}

/// struct for passing parameters to the method [`submit_form_by_key`]
#[derive(Clone, Debug)]
pub struct SubmitFormByKeyParams {
    /// The key of the process definition to submit the form for.
    pub key: String,
    pub start_process_instance_form_dto: Option<models::StartProcessInstanceFormDto>
}

impl SubmitFormByKeyParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String) -> Self {
        Self { key, start_process_instance_form_dto: None }
    }
}

/// struct for passing parameters to the method [`submit_form_by_key_and_tenant_id`]
#[derive(Clone, Debug)]
pub struct SubmitFormByKeyAndTenantIdParams {
    /// The key of the process definition to submit the form for.
    pub key: String,
    /// The id of the tenant the process definition belongs to.
    pub tenant_id: String,
    pub start_process_instance_form_dto: Option<models::StartProcessInstanceFormDto>
}

impl SubmitFormByKeyAndTenantIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String, tenant_id: String) -> Self {
        Self { key, tenant_id, start_process_instance_form_dto: None }
    }
}

/// struct for passing parameters to the method [`update_history_time_to_live_by_process_definition_id`]
#[derive(Clone, Debug)]
pub struct UpdateHistoryTimeToLiveByProcessDefinitionIdParams {
    /// The id of the process definition to change history time to live.
    pub id: String,
    pub history_time_to_live_dto: Option<models::HistoryTimeToLiveDto>
}

impl UpdateHistoryTimeToLiveByProcessDefinitionIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, history_time_to_live_dto: None }
    }
}

/// struct for passing parameters to the method [`update_history_time_to_live_by_process_definition_key`]
#[derive(Clone, Debug)]
pub struct UpdateHistoryTimeToLiveByProcessDefinitionKeyParams {
    /// The key of the process definition to change history time to live.
    pub key: String,
    pub history_time_to_live_dto: Option<models::HistoryTimeToLiveDto>
}

impl UpdateHistoryTimeToLiveByProcessDefinitionKeyParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String) -> Self {
        Self { key, history_time_to_live_dto: None }
    }
}

/// struct for passing parameters to the method [`update_history_time_to_live_by_process_definition_key_and_tenant_id`]
#[derive(Clone, Debug)]
pub struct UpdateHistoryTimeToLiveByProcessDefinitionKeyAndTenantIdParams {
    /// The key of the process definition to change history time to live.
    pub key: String,
    /// The id of the tenant the process definition belongs to.
    pub tenant_id: String,
    pub history_time_to_live_dto: Option<models::HistoryTimeToLiveDto>
}

impl UpdateHistoryTimeToLiveByProcessDefinitionKeyAndTenantIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String, tenant_id: String) -> Self {
        Self { key, tenant_id, history_time_to_live_dto: None }
    }
}

/// struct for passing parameters to the method [`update_process_definition_suspension_state`]
#[derive(Clone, Debug, Default)]
pub struct UpdateProcessDefinitionSuspensionStateParams {
    /// **Note**: Unallowed property is `processDefinitionId`.
    pub process_definition_suspension_state_dto: Option<models::ProcessDefinitionSuspensionStateDto>
}

/// struct for passing parameters to the method [`update_process_definition_suspension_state_by_id`]
#[derive(Clone, Debug)]
pub struct UpdateProcessDefinitionSuspensionStateByIdParams {
    /// The id of the process definition to activate or suspend.
    pub id: String,
    /// **Note**: Unallowed properties are `processDefinitionId` and `processDefinitionKey`.
    pub process_definition_suspension_state_dto: Option<models::ProcessDefinitionSuspensionStateDto>
}

impl UpdateProcessDefinitionSuspensionStateByIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, process_definition_suspension_state_dto: None }
    }
}

/// struct for passing parameters to the method [`update_process_definition_suspension_state_by_key`]
#[derive(Clone, Debug)]
pub struct UpdateProcessDefinitionSuspensionStateByKeyParams {
    /// The key of the process definition (the latest version thereof) to be activated/suspended.
    pub key: String,
    /// **Note**: Unallowed properties are `processDefinitionId` and `processDefinitionKey`.
    pub process_definition_suspension_state_dto: Option<models::ProcessDefinitionSuspensionStateDto>
}

impl UpdateProcessDefinitionSuspensionStateByKeyParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String) -> Self {
        Self { key, process_definition_suspension_state_dto: None }
    }
}

/// struct for passing parameters to the method [`update_process_definition_suspension_state_by_key_and_tenant_id`]
#[derive(Clone, Debug)]
pub struct UpdateProcessDefinitionSuspensionStateByKeyAndTenantIdParams {
    /// The key of the process definition (the latest version thereof) to be activated/suspended.
    pub key: String,
    /// The id of the tenant the process definition belongs to.
    pub tenant_id: String,
    /// **Note**: Unallowed properties are `processDefinitionId` and `processDefinitionKey`.
    pub process_definition_suspension_state_dto: Option<models::ProcessDefinitionSuspensionStateDto>
}

impl UpdateProcessDefinitionSuspensionStateByKeyAndTenantIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(key: String, tenant_id: String) -> Self {
        Self { key, tenant_id, process_definition_suspension_state_dto: None }
    }
}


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
pub async fn delete_process_definition(configuration: &configuration::Configuration, params: DeleteProcessDefinitionParams) -> Result<(), Error<DeleteProcessDefinitionError>> {

    let uri_str = format!("{}/process-definition/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::DELETE, &uri_str);

    if let Some(ref param_value) = params.cascade {
        req_builder = req_builder.query(&[("cascade", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.skip_custom_listeners {
        req_builder = req_builder.query(&[("skipCustomListeners", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.skip_io_mappings {
        req_builder = req_builder.query(&[("skipIoMappings", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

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

/// Deletes process definitions by a given key which belong to no tenant id.
pub async fn delete_process_definitions_by_key(configuration: &configuration::Configuration, params: DeleteProcessDefinitionsByKeyParams) -> Result<(), Error<DeleteProcessDefinitionsByKeyError>> {

    let uri_str = format!("{}/process-definition/key/{key}", configuration.base_path, key=crate::apis::path_segment(&params.key)?);
    let mut req_builder = configuration.client.request(reqwest::Method::DELETE, &uri_str);

    if let Some(ref param_value) = params.cascade {
        req_builder = req_builder.query(&[("cascade", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.skip_custom_listeners {
        req_builder = req_builder.query(&[("skipCustomListeners", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.skip_io_mappings {
        req_builder = req_builder.query(&[("skipIoMappings", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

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

/// Deletes process definitions by a given key and which belong to a tenant id.
pub async fn delete_process_definitions_by_key_and_tenant_id(configuration: &configuration::Configuration, params: DeleteProcessDefinitionsByKeyAndTenantIdParams) -> Result<(), Error<DeleteProcessDefinitionsByKeyAndTenantIdError>> {

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}", configuration.base_path, key=crate::apis::path_segment(&params.key)?, tenant_id=crate::apis::path_segment(&params.tenant_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::DELETE, &uri_str);

    if let Some(ref param_value) = params.cascade {
        req_builder = req_builder.query(&[("cascade", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.skip_custom_listeners {
        req_builder = req_builder.query(&[("skipCustomListeners", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.skip_io_mappings {
        req_builder = req_builder.query(&[("skipIoMappings", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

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

/// Retrieves runtime statistics of a given process definition, grouped by activities. These statistics include the number of running activity instances, optionally the number of failed jobs and also optionally the number of incidents either grouped by incident types or for a specific incident type. **Note**: This does not include historic data.
pub async fn get_activity_statistics(configuration: &configuration::Configuration, params: GetActivityStatisticsParams) -> Result<Vec<models::ActivityStatisticsResultDto>, Error<GetActivityStatisticsError>> {

    let uri_str = format!("{}/process-definition/{id}/statistics", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.failed_jobs {
        req_builder = req_builder.query(&[("failedJobs", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incidents {
        req_builder = req_builder.query(&[("incidents", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incidents_for_type {
        req_builder = req_builder.query(&[("incidentsForType", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::ActivityStatisticsResultDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::ActivityStatisticsResultDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves runtime statistics of the latest version of the given process definition which belongs to no tenant, grouped by activities. These statistics include the number of running activity instances, optionally the number of failed jobs and also optionally the number of incidents either grouped by incident types or for a specific incident type. **Note**: This does not include historic data.
pub async fn get_activity_statistics_by_process_definition_key(configuration: &configuration::Configuration, params: GetActivityStatisticsByProcessDefinitionKeyParams) -> Result<Vec<models::ActivityStatisticsResultDto>, Error<GetActivityStatisticsByProcessDefinitionKeyError>> {

    let uri_str = format!("{}/process-definition/key/{key}/statistics", configuration.base_path, key=crate::apis::path_segment(&params.key)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.failed_jobs {
        req_builder = req_builder.query(&[("failedJobs", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incidents {
        req_builder = req_builder.query(&[("incidents", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incidents_for_type {
        req_builder = req_builder.query(&[("incidentsForType", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::ActivityStatisticsResultDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::ActivityStatisticsResultDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves runtime statistics of the latest version of the given process definition for a tenant, grouped by activities. These statistics include the number of running activity instances, optionally the number of failed jobs and also optionally the number of incidents either grouped by incident types or for a specific incident type. **Note**: This does not include historic data.
pub async fn get_activity_statistics_by_process_definition_key_and_tenant_id(configuration: &configuration::Configuration, params: GetActivityStatisticsByProcessDefinitionKeyAndTenantIdParams) -> Result<Vec<models::ActivityStatisticsResultDto>, Error<GetActivityStatisticsByProcessDefinitionKeyAndTenantIdError>> {

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}/statistics", configuration.base_path, key=crate::apis::path_segment(&params.key)?, tenant_id=crate::apis::path_segment(&params.tenant_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.failed_jobs {
        req_builder = req_builder.query(&[("failedJobs", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incidents {
        req_builder = req_builder.query(&[("incidents", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incidents_for_type {
        req_builder = req_builder.query(&[("incidentsForType", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::ActivityStatisticsResultDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::ActivityStatisticsResultDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the deployed form that can be referenced from a start event. For further information please refer to [User Guide](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#embedded-task-forms).
pub async fn get_deployed_start_form(configuration: &configuration::Configuration, params: GetDeployedStartFormParams) -> Result<String, Error<GetDeployedStartFormError>> {

    let uri_str = format!("{}/process-definition/{id}/deployed-start-form", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        Ok(crate::http::read_text(resp, status, &url).await?)
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the deployed form that can be referenced from a start event. For further information please refer to [User Guide](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#embedded-task-forms).
pub async fn get_deployed_start_form_by_key(configuration: &configuration::Configuration, params: GetDeployedStartFormByKeyParams) -> Result<String, Error<GetDeployedStartFormByKeyError>> {

    let uri_str = format!("{}/process-definition/key/{key}/deployed-start-form", configuration.base_path, key=crate::apis::path_segment(&params.key)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        Ok(crate::http::read_text(resp, status, &url).await?)
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the deployed form that can be referenced from a start event. For further information please refer to [User Guide](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#embedded-task-forms).
pub async fn get_deployed_start_form_by_key_and_tenant_id(configuration: &configuration::Configuration, params: GetDeployedStartFormByKeyAndTenantIdParams) -> Result<String, Error<GetDeployedStartFormByKeyAndTenantIdError>> {

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}/deployed-start-form", configuration.base_path, key=crate::apis::path_segment(&params.key)?, tenant_id=crate::apis::path_segment(&params.tenant_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        Ok(crate::http::read_text(resp, status, &url).await?)
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the latest version of the process definition for tenant according to the `ProcessDefinition` interface in the engine.
pub async fn get_latest_process_definition_by_tenant_id(configuration: &configuration::Configuration, params: GetLatestProcessDefinitionByTenantIdParams) -> Result<models::ProcessDefinitionDto, Error<GetLatestProcessDefinitionByTenantIdError>> {

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}", configuration.base_path, key=crate::apis::path_segment(&params.key)?, tenant_id=crate::apis::path_segment(&params.tenant_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessDefinitionDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessDefinitionDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves a process definition according to the `ProcessDefinition` interface in the engine.
pub async fn get_process_definition(configuration: &configuration::Configuration, params: GetProcessDefinitionParams) -> Result<models::ProcessDefinitionDto, Error<GetProcessDefinitionError>> {

    let uri_str = format!("{}/process-definition/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessDefinitionDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessDefinitionDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the BPMN 2.0 XML of a process definition.
pub async fn get_process_definition_bpmn20_xml(configuration: &configuration::Configuration, params: GetProcessDefinitionBpmn20XmlParams) -> Result<models::ProcessDefinitionDiagramDto, Error<GetProcessDefinitionBpmn20XmlError>> {

    let uri_str = format!("{}/process-definition/{id}/xml", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessDefinitionDiagramDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessDefinitionDiagramDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves latest version the BPMN 2.0 XML of a process definition.
pub async fn get_process_definition_bpmn20_xml_by_key(configuration: &configuration::Configuration, params: GetProcessDefinitionBpmn20XmlByKeyParams) -> Result<models::ProcessDefinitionDiagramDto, Error<GetProcessDefinitionBpmn20XmlByKeyError>> {

    let uri_str = format!("{}/process-definition/key/{key}/xml", configuration.base_path, key=crate::apis::path_segment(&params.key)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessDefinitionDiagramDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessDefinitionDiagramDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves latest version the BPMN 2.0 XML of a process definition. Returns the XML for the latest version of the process definition for tenant.
pub async fn get_process_definition_bpmn20_xml_by_key_and_tenant_id(configuration: &configuration::Configuration, params: GetProcessDefinitionBpmn20XmlByKeyAndTenantIdParams) -> Result<models::ProcessDefinitionDiagramDto, Error<GetProcessDefinitionBpmn20XmlByKeyAndTenantIdError>> {

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}/xml", configuration.base_path, key=crate::apis::path_segment(&params.key)?, tenant_id=crate::apis::path_segment(&params.tenant_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessDefinitionDiagramDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessDefinitionDiagramDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the latest version of the process definition which belongs to no tenant according to the `ProcessDefinition` interface in the engine.
pub async fn get_process_definition_by_key(configuration: &configuration::Configuration, params: GetProcessDefinitionByKeyParams) -> Result<models::ProcessDefinitionDto, Error<GetProcessDefinitionByKeyError>> {

    let uri_str = format!("{}/process-definition/key/{key}", configuration.base_path, key=crate::apis::path_segment(&params.key)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessDefinitionDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessDefinitionDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the diagram of a process definition.  If the process definition's deployment contains an image resource with the same file name as the process definition, the deployed image will be returned by the Get Diagram endpoint. Example: `someProcess.bpmn` and `someProcess.png`. Supported file extentions for the image are: `svg`, `png`, `jpg`, and `gif`.
pub async fn get_process_definition_diagram(configuration: &configuration::Configuration, params: GetProcessDefinitionDiagramParams) -> Result<Option<reqwest::Response>, Error<GetProcessDefinitionDiagramError>> {

    let uri_str = format!("{}/process-definition/{id}/diagram", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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

/// Retrieves the diagram for the latest version of the process definition which belongs to no tenant.  If the process definition's deployment contains an image resource with the same file name as the process definition, the deployed image will be returned by the Get Diagram endpoint. Example: `someProcess.bpmn` and `someProcess.png`. Supported file extentions for the image are: `svg`, `png`, `jpg`, and `gif`.
pub async fn get_process_definition_diagram_by_key(configuration: &configuration::Configuration, params: GetProcessDefinitionDiagramByKeyParams) -> Result<Option<reqwest::Response>, Error<GetProcessDefinitionDiagramByKeyError>> {

    let uri_str = format!("{}/process-definition/key/{key}/diagram", configuration.base_path, key=crate::apis::path_segment(&params.key)?);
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

/// Retrieves the diagram for the latest version of the process definition for tenant.  If the process definition's deployment contains an image resource with the same file name as the process definition, the deployed image will be returned by the Get Diagram endpoint. Example: `someProcess.bpmn` and `someProcess.png`. Supported file extentions for the image are: `svg`, `png`, `jpg`, and `gif`.
pub async fn get_process_definition_diagram_by_key_and_tenant_id(configuration: &configuration::Configuration, params: GetProcessDefinitionDiagramByKeyAndTenantIdParams) -> Result<Option<reqwest::Response>, Error<GetProcessDefinitionDiagramByKeyAndTenantIdError>> {

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}/diagram", configuration.base_path, key=crate::apis::path_segment(&params.key)?, tenant_id=crate::apis::path_segment(&params.tenant_id)?);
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

/// Retrieves runtime statistics of the process engine, grouped by process definitions. These statistics include the number of running process instances, optionally the number of failed jobs and also optionally the number of incidents either grouped by incident types or for a specific incident type. **Note**: This does not include historic data.
pub async fn get_process_definition_statistics(configuration: &configuration::Configuration, params: GetProcessDefinitionStatisticsParams) -> Result<Vec<models::ProcessDefinitionStatisticsResultDto>, Error<GetProcessDefinitionStatisticsError>> {

    let uri_str = format!("{}/process-definition/statistics", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.failed_jobs {
        req_builder = req_builder.query(&[("failedJobs", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incidents {
        req_builder = req_builder.query(&[("incidents", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incidents_for_type {
        req_builder = req_builder.query(&[("incidentsForType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.root_incidents {
        req_builder = req_builder.query(&[("rootIncidents", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::ProcessDefinitionStatisticsResultDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::ProcessDefinitionStatisticsResultDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for process definitions that fulfill given parameters. Parameters may be the properties of  process definitions, such as the name, key or version. The size of the result set can be retrieved by using the [Get Definition Count](#tag/Process-Definition/operation/getProcessDefinitionsCount) method.
pub async fn get_process_definitions(configuration: &configuration::Configuration, params: GetProcessDefinitionsParams) -> Result<Vec<models::ProcessDefinitionDto>, Error<GetProcessDefinitionsError>> {

    let uri_str = format!("{}/process-definition", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id_in {
        req_builder = req_builder.query(&[("processDefinitionIdIn", &param_value.to_string())]);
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
    if let Some(ref param_value) = params.keys_in {
        req_builder = req_builder.query(&[("keysIn", &param_value.to_string())]);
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
    if let Some(ref param_value) = params.startable_by {
        req_builder = req_builder.query(&[("startableBy", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.active {
        req_builder = req_builder.query(&[("active", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.suspended {
        req_builder = req_builder.query(&[("suspended", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_id {
        req_builder = req_builder.query(&[("incidentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_type {
        req_builder = req_builder.query(&[("incidentType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_message {
        req_builder = req_builder.query(&[("incidentMessage", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_message_like {
        req_builder = req_builder.query(&[("incidentMessageLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.include_process_definitions_without_tenant_id {
        req_builder = req_builder.query(&[("includeProcessDefinitionsWithoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.version_tag {
        req_builder = req_builder.query(&[("versionTag", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.version_tag_like {
        req_builder = req_builder.query(&[("versionTagLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_version_tag {
        req_builder = req_builder.query(&[("withoutVersionTag", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.startable_in_tasklist {
        req_builder = req_builder.query(&[("startableInTasklist", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.not_startable_in_tasklist {
        req_builder = req_builder.query(&[("notStartableInTasklist", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.startable_permission_check {
        req_builder = req_builder.query(&[("startablePermissionCheck", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::ProcessDefinitionDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::ProcessDefinitionDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Requests the number of process definitions that fulfill the query criteria. Takes the same filtering parameters as the [Get Definitions](#tag/Process-Definition/operation/getProcessDefinitions) method.
pub async fn get_process_definitions_count(configuration: &configuration::Configuration, params: GetProcessDefinitionsCountParams) -> Result<models::CountResultDto, Error<GetProcessDefinitionsCountError>> {

    let uri_str = format!("{}/process-definition/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id_in {
        req_builder = req_builder.query(&[("processDefinitionIdIn", &param_value.to_string())]);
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
    if let Some(ref param_value) = params.keys_in {
        req_builder = req_builder.query(&[("keysIn", &param_value.to_string())]);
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
    if let Some(ref param_value) = params.startable_by {
        req_builder = req_builder.query(&[("startableBy", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.active {
        req_builder = req_builder.query(&[("active", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.suspended {
        req_builder = req_builder.query(&[("suspended", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_id {
        req_builder = req_builder.query(&[("incidentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_type {
        req_builder = req_builder.query(&[("incidentType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_message {
        req_builder = req_builder.query(&[("incidentMessage", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_message_like {
        req_builder = req_builder.query(&[("incidentMessageLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.include_process_definitions_without_tenant_id {
        req_builder = req_builder.query(&[("includeProcessDefinitionsWithoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.version_tag {
        req_builder = req_builder.query(&[("versionTag", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.version_tag_like {
        req_builder = req_builder.query(&[("versionTagLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_version_tag {
        req_builder = req_builder.query(&[("withoutVersionTag", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.startable_in_tasklist {
        req_builder = req_builder.query(&[("startableInTasklist", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.not_startable_in_tasklist {
        req_builder = req_builder.query(&[("notStartableInTasklist", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.startable_permission_check {
        req_builder = req_builder.query(&[("startablePermissionCheck", &param_value.to_string())]);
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

/// Retrieves the rendered form for a process definition. This method can be used to get the HTML rendering of a [Generated Task Form](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#generated-task-forms).
pub async fn get_rendered_start_form(configuration: &configuration::Configuration, params: GetRenderedStartFormParams) -> Result<String, Error<GetRenderedStartFormError>> {

    let uri_str = format!("{}/process-definition/{id}/rendered-form", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        Ok(crate::http::read_text(resp, status, &url).await?)
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves  the rendered form for the latest version of the process definition which belongs to no tenant. This method can be used to get the HTML rendering of a [Generated Task Form](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#generated-task-forms).
pub async fn get_rendered_start_form_by_key(configuration: &configuration::Configuration, params: GetRenderedStartFormByKeyParams) -> Result<String, Error<GetRenderedStartFormByKeyError>> {

    let uri_str = format!("{}/process-definition/key/{key}/rendered-form", configuration.base_path, key=crate::apis::path_segment(&params.key)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        Ok(crate::http::read_text(resp, status, &url).await?)
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves  the rendered form for the latest version of the process definition for a tenant. This method can be used to get the HTML rendering of a [Generated Task Form](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#generated-task-forms).
pub async fn get_rendered_start_form_by_key_and_tenant_id(configuration: &configuration::Configuration, params: GetRenderedStartFormByKeyAndTenantIdParams) -> Result<String, Error<GetRenderedStartFormByKeyAndTenantIdError>> {

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}/rendered-form", configuration.base_path, key=crate::apis::path_segment(&params.key)?, tenant_id=crate::apis::path_segment(&params.tenant_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        Ok(crate::http::read_text(resp, status, &url).await?)
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the key of the start form for a process definition. The form key corresponds to the `FormData#formKey` property in the engine.
pub async fn get_start_form(configuration: &configuration::Configuration, params: GetStartFormParams) -> Result<models::FormDto, Error<GetStartFormError>> {

    let uri_str = format!("{}/process-definition/{id}/startForm", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::FormDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::FormDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the key of the start form for the latest version of the process definition which belongs to no tenant. The form key corresponds to the `FormData#formKey` property in the engine.
pub async fn get_start_form_by_key(configuration: &configuration::Configuration, params: GetStartFormByKeyParams) -> Result<models::FormDto, Error<GetStartFormByKeyError>> {

    let uri_str = format!("{}/process-definition/key/{key}/startForm", configuration.base_path, key=crate::apis::path_segment(&params.key)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::FormDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::FormDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the key of the start form for the latest version of the process definition for a tenant. The form key corresponds to the `FormData#formKey` property in the engine.
pub async fn get_start_form_by_key_and_tenant_id(configuration: &configuration::Configuration, params: GetStartFormByKeyAndTenantIdParams) -> Result<models::FormDto, Error<GetStartFormByKeyAndTenantIdError>> {

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}/startForm", configuration.base_path, key=crate::apis::path_segment(&params.key)?, tenant_id=crate::apis::path_segment(&params.tenant_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::FormDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::FormDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the start form variables for a process definition (only if they are defined via the  [Generated Task Form](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#generated-task-forms) approach). The start form variables take form data specified on the start event into account. If form fields are defined, the variable types and default values of the form fields are taken into account.
pub async fn get_start_form_variables(configuration: &configuration::Configuration, params: GetStartFormVariablesParams) -> Result<std::collections::HashMap<String, models::VariableValueDto>, Error<GetStartFormVariablesError>> {

    let uri_str = format!("{}/process-definition/{id}/form-variables", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.variable_names {
        req_builder = req_builder.query(&[("variableNames", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.deserialize_values {
        req_builder = req_builder.query(&[("deserializeValues", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the start form variables for the latest process definition which belongs to no tenant (only if they are defined via the  [Generated Task Form](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#generated-task-forms) approach). The start form variables take form data specified on the start event into account. If form fields are defined, the variable types and default values of the form fields are taken into account.
pub async fn get_start_form_variables_by_key(configuration: &configuration::Configuration, params: GetStartFormVariablesByKeyParams) -> Result<std::collections::HashMap<String, models::VariableValueDto>, Error<GetStartFormVariablesByKeyError>> {

    let uri_str = format!("{}/process-definition/key/{key}/form-variables", configuration.base_path, key=crate::apis::path_segment(&params.key)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.variable_names {
        req_builder = req_builder.query(&[("variableNames", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.deserialize_values {
        req_builder = req_builder.query(&[("deserializeValues", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the start form variables for the latest process definition for a tenant (only if they are defined via the  [Generated Task Form](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#generated-task-forms) approach). The start form variables take form data specified on the start event into account. If form fields are defined, the variable types and default values of the form fields are taken into account.
pub async fn get_start_form_variables_by_key_and_tenant_id(configuration: &configuration::Configuration, params: GetStartFormVariablesByKeyAndTenantIdParams) -> Result<std::collections::HashMap<String, models::VariableValueDto>, Error<GetStartFormVariablesByKeyAndTenantIdError>> {

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}/form-variables", configuration.base_path, key=crate::apis::path_segment(&params.key)?, tenant_id=crate::apis::path_segment(&params.tenant_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.variable_names {
        req_builder = req_builder.query(&[("variableNames", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.deserialize_values {
        req_builder = req_builder.query(&[("deserializeValues", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// For the given process, returns a list of called process definitions corresponding to the `CalledProcessDefinition` interface in the engine. The list contains all process definitions that are referenced statically by call activities in the given process. This endpoint does not resolve process definitions that are referenced with expressions. Each called process definition contains a list of call activity ids, which specifies the call activities that are calling that process. This endpoint does not resolve references to case definitions.
pub async fn get_static_called_process_definitions(configuration: &configuration::Configuration, params: GetStaticCalledProcessDefinitionsParams) -> Result<Vec<models::CalledProcessDefinitionDto>, Error<GetStaticCalledProcessDefinitionsError>> {

    let uri_str = format!("{}/process-definition/{id}/static-called-process-definitions", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::CalledProcessDefinitionDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::CalledProcessDefinitionDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Restarts process instances that were canceled or terminated synchronously. Can also restart completed process instances. It will create a new instance using the original instance information. To execute the restart asynchronously, use the [Restart Process Instance Async](#tag/Process-Definition/operation/restartProcessInstanceAsyncOperation) method.  For more information about the difference between synchronous and asynchronous execution, please refer to the related section of the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/process-instance-restart/#execution).
pub async fn restart_process_instance(configuration: &configuration::Configuration, params: RestartProcessInstanceParams) -> Result<(), Error<RestartProcessInstanceError>> {

    let uri_str = format!("{}/process-definition/{id}/restart", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.restart_process_instance_dto);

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

/// Restarts process instances that were canceled or terminated asynchronously. Can also restart completed process instances. It will create a new instance using the original instance information. To execute the restart asynchronously, use the [Restart Process Instance](#tag/Process-Definition/operation/restartProcessInstance) method.  For more information about the difference between synchronous and asynchronous execution, please refer to the related section of the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/process-instance-restart/#execution).
pub async fn restart_process_instance_async_operation(configuration: &configuration::Configuration, params: RestartProcessInstanceAsyncOperationParams) -> Result<models::BatchDto, Error<RestartProcessInstanceAsyncOperationError>> {

    let uri_str = format!("{}/process-definition/{id}/restart-async", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.restart_process_instance_dto);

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

/// Instantiates a given process definition. Process variables and business key may be supplied in the request body.
pub async fn start_process_instance(configuration: &configuration::Configuration, params: StartProcessInstanceParams) -> Result<models::ProcessInstanceWithVariablesDto, Error<StartProcessInstanceError>> {

    let uri_str = format!("{}/process-definition/{id}/start", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.start_process_instance_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessInstanceWithVariablesDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessInstanceWithVariablesDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Instantiates a given process definition, starts the latest version of the process definition which belongs to no tenant. Process variables and business key may be supplied in the request body.
pub async fn start_process_instance_by_key(configuration: &configuration::Configuration, params: StartProcessInstanceByKeyParams) -> Result<models::ProcessInstanceWithVariablesDto, Error<StartProcessInstanceByKeyError>> {

    let uri_str = format!("{}/process-definition/key/{key}/start", configuration.base_path, key=crate::apis::path_segment(&params.key)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.start_process_instance_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessInstanceWithVariablesDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessInstanceWithVariablesDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Instantiates a given process definition, starts the latest version of the process definition for tenant. Process variables and business key may be supplied in the request body.
pub async fn start_process_instance_by_key_and_tenant_id(configuration: &configuration::Configuration, params: StartProcessInstanceByKeyAndTenantIdParams) -> Result<models::ProcessInstanceWithVariablesDto, Error<StartProcessInstanceByKeyAndTenantIdError>> {

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}/start", configuration.base_path, key=crate::apis::path_segment(&params.key)?, tenant_id=crate::apis::path_segment(&params.tenant_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.start_process_instance_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessInstanceWithVariablesDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessInstanceWithVariablesDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Starts a process instance using a set of process variables and the business key. If the start event has Form Field Metadata defined, the process engine will perform backend validation for any form fields which have validators defined. See [Documentation on Generated Task Forms](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#generated-task-forms).
pub async fn submit_form(configuration: &configuration::Configuration, params: SubmitFormParams) -> Result<models::ProcessInstanceDto, Error<SubmitFormError>> {

    let uri_str = format!("{}/process-definition/{id}/submit-form", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.start_process_instance_form_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessInstanceDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessInstanceDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Starts the latest version of the process definition which belongs to no tenant using a set of process variables and the business key. If the start event has Form Field Metadata defined, the process engine will perform backend validation for any form fields which have validators defined. See [Documentation on Generated Task Forms](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#generated-task-forms).
pub async fn submit_form_by_key(configuration: &configuration::Configuration, params: SubmitFormByKeyParams) -> Result<models::ProcessInstanceDto, Error<SubmitFormByKeyError>> {

    let uri_str = format!("{}/process-definition/key/{key}/submit-form", configuration.base_path, key=crate::apis::path_segment(&params.key)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.start_process_instance_form_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessInstanceDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessInstanceDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Starts the latest version of the process definition for a tenant using a set of process variables and the business key. If the start event has Form Field Metadata defined, the process engine will perform backend validation for any form fields which have validators defined. See [Documentation on Generated Task Forms](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#generated-task-forms).
pub async fn submit_form_by_key_and_tenant_id(configuration: &configuration::Configuration, params: SubmitFormByKeyAndTenantIdParams) -> Result<models::ProcessInstanceDto, Error<SubmitFormByKeyAndTenantIdError>> {

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}/submit-form", configuration.base_path, key=crate::apis::path_segment(&params.key)?, tenant_id=crate::apis::path_segment(&params.tenant_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.start_process_instance_form_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessInstanceDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessInstanceDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Updates history time to live for process definition. The field is used within [History cleanup](https://docs.operaton.org/docs/documentation/user-guide/process-engine/history/history-cleanup). The value of the update is mandatory by default and does not allow `null` values. To enable them, please set the feature flag `enforceHistoryTimeToLive` to `false`. Read more in [Configuration Properties] (https://docs.operaton.org/docs/documentation/reference/deployment-descriptors/tags/process-engine#configuration-properties)
pub async fn update_history_time_to_live_by_process_definition_id(configuration: &configuration::Configuration, params: UpdateHistoryTimeToLiveByProcessDefinitionIdParams) -> Result<(), Error<UpdateHistoryTimeToLiveByProcessDefinitionIdError>> {

    let uri_str = format!("{}/process-definition/{id}/history-time-to-live", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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

/// Updates history time to live for the latest version of the process definition which belongs to no tenant. The field is used within [History cleanup](https://docs.operaton.org/docs/documentation/user-guide/process-engine/history/history-cleanup). The value of the update is mandatory by default and does not allow `null` values. To enable them, please set the feature flag `enforceHistoryTimeToLive` to `false`. Read more in [Configuration Properties] (https://docs.operaton.org/docs/documentation/reference/deployment-descriptors/tags/process-engine#configuration-properties)
pub async fn update_history_time_to_live_by_process_definition_key(configuration: &configuration::Configuration, params: UpdateHistoryTimeToLiveByProcessDefinitionKeyParams) -> Result<(), Error<UpdateHistoryTimeToLiveByProcessDefinitionKeyError>> {

    let uri_str = format!("{}/process-definition/key/{key}/history-time-to-live", configuration.base_path, key=crate::apis::path_segment(&params.key)?);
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

/// Updates history time to live for the latest version of the process definition for a tenant. The field is used within [History cleanup](https://docs.operaton.org/docs/documentation/user-guide/process-engine/history/history-cleanup).
pub async fn update_history_time_to_live_by_process_definition_key_and_tenant_id(configuration: &configuration::Configuration, params: UpdateHistoryTimeToLiveByProcessDefinitionKeyAndTenantIdParams) -> Result<(), Error<UpdateHistoryTimeToLiveByProcessDefinitionKeyAndTenantIdError>> {

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}/history-time-to-live", configuration.base_path, key=crate::apis::path_segment(&params.key)?, tenant_id=crate::apis::path_segment(&params.tenant_id)?);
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

/// Activates or suspends process definitions with the given process definition key.
pub async fn update_process_definition_suspension_state(configuration: &configuration::Configuration, params: UpdateProcessDefinitionSuspensionStateParams) -> Result<(), Error<UpdateProcessDefinitionSuspensionStateError>> {

    let uri_str = format!("{}/process-definition/suspended", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.process_definition_suspension_state_dto);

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

/// Activates or suspends a given process definition by id.
pub async fn update_process_definition_suspension_state_by_id(configuration: &configuration::Configuration, params: UpdateProcessDefinitionSuspensionStateByIdParams) -> Result<(), Error<UpdateProcessDefinitionSuspensionStateByIdError>> {

    let uri_str = format!("{}/process-definition/{id}/suspended", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.process_definition_suspension_state_dto);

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

/// Activates or suspends a given process definition by latest version of process definition key which belongs to no tenant.
pub async fn update_process_definition_suspension_state_by_key(configuration: &configuration::Configuration, params: UpdateProcessDefinitionSuspensionStateByKeyParams) -> Result<(), Error<UpdateProcessDefinitionSuspensionStateByKeyError>> {

    let uri_str = format!("{}/process-definition/key/{key}/suspended", configuration.base_path, key=crate::apis::path_segment(&params.key)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.process_definition_suspension_state_dto);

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

/// Activates or suspends a given process definition by the latest version of the process definition for tenant.
pub async fn update_process_definition_suspension_state_by_key_and_tenant_id(configuration: &configuration::Configuration, params: UpdateProcessDefinitionSuspensionStateByKeyAndTenantIdParams) -> Result<(), Error<UpdateProcessDefinitionSuspensionStateByKeyAndTenantIdError>> {

    let uri_str = format!("{}/process-definition/key/{key}/tenant-id/{tenant_id}/suspended", configuration.base_path, key=crate::apis::path_segment(&params.key)?, tenant_id=crate::apis::path_segment(&params.tenant_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.process_definition_suspension_state_dto);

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


impl crate::error::ErrorEntity for DeleteProcessDefinitionError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for DeleteProcessDefinitionsByKeyError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            403 => crate::http::parse_model(body).ok().map(Self::Status403),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for DeleteProcessDefinitionsByKeyAndTenantIdError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            403 => crate::http::parse_model(body).ok().map(Self::Status403),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetActivityStatisticsError {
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

impl crate::error::ErrorEntity for GetActivityStatisticsByProcessDefinitionKeyError {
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

impl crate::error::ErrorEntity for GetActivityStatisticsByProcessDefinitionKeyAndTenantIdError {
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

impl crate::error::ErrorEntity for GetDeployedStartFormError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            403 => crate::http::parse_model(body).ok().map(Self::Status403),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetDeployedStartFormByKeyError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            403 => crate::http::parse_model(body).ok().map(Self::Status403),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetDeployedStartFormByKeyAndTenantIdError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            403 => crate::http::parse_model(body).ok().map(Self::Status403),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetLatestProcessDefinitionByTenantIdError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetProcessDefinitionError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetProcessDefinitionBpmn20XmlError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            403 => crate::http::parse_model(body).ok().map(Self::Status403),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetProcessDefinitionBpmn20XmlByKeyError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            403 => crate::http::parse_model(body).ok().map(Self::Status403),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetProcessDefinitionBpmn20XmlByKeyAndTenantIdError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            403 => crate::http::parse_model(body).ok().map(Self::Status403),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetProcessDefinitionByKeyError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetProcessDefinitionDiagramError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetProcessDefinitionDiagramByKeyError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetProcessDefinitionDiagramByKeyAndTenantIdError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetProcessDefinitionStatisticsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetProcessDefinitionsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetProcessDefinitionsCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetRenderedStartFormError {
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

impl crate::error::ErrorEntity for GetRenderedStartFormByKeyError {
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

impl crate::error::ErrorEntity for GetRenderedStartFormByKeyAndTenantIdError {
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

impl crate::error::ErrorEntity for GetStartFormError {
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

impl crate::error::ErrorEntity for GetStartFormByKeyError {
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

impl crate::error::ErrorEntity for GetStartFormByKeyAndTenantIdError {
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

impl crate::error::ErrorEntity for GetStartFormVariablesError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetStartFormVariablesByKeyError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetStartFormVariablesByKeyAndTenantIdError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetStaticCalledProcessDefinitionsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for RestartProcessInstanceError {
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

impl crate::error::ErrorEntity for RestartProcessInstanceAsyncOperationError {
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

impl crate::error::ErrorEntity for StartProcessInstanceError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for StartProcessInstanceByKeyError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for StartProcessInstanceByKeyAndTenantIdError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SubmitFormError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SubmitFormByKeyError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SubmitFormByKeyAndTenantIdError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for UpdateHistoryTimeToLiveByProcessDefinitionIdError {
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

impl crate::error::ErrorEntity for UpdateHistoryTimeToLiveByProcessDefinitionKeyError {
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

impl crate::error::ErrorEntity for UpdateHistoryTimeToLiveByProcessDefinitionKeyAndTenantIdError {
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

impl crate::error::ErrorEntity for UpdateProcessDefinitionSuspensionStateError {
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

impl crate::error::ErrorEntity for UpdateProcessDefinitionSuspensionStateByIdError {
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

impl crate::error::ErrorEntity for UpdateProcessDefinitionSuspensionStateByKeyError {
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

impl crate::error::ErrorEntity for UpdateProcessDefinitionSuspensionStateByKeyAndTenantIdError {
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
