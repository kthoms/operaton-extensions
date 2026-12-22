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

/// struct for passing parameters to the method [`available_tenant_group_members_operations`]
#[derive(Clone, Debug)]
pub struct AvailableTenantGroupMembersOperationsParams {
    /// The id of the tenant
    pub id: String
}

impl AvailableTenantGroupMembersOperationsParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`available_tenant_instance_operations`]
#[derive(Clone, Debug)]
pub struct AvailableTenantInstanceOperationsParams {
    /// The id of the tenant
    pub id: String
}

impl AvailableTenantInstanceOperationsParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`available_tenant_user_members_operations`]
#[derive(Clone, Debug)]
pub struct AvailableTenantUserMembersOperationsParams {
    /// The id of the tenant
    pub id: String
}

impl AvailableTenantUserMembersOperationsParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`create_group_membership`]
#[derive(Clone, Debug)]
pub struct CreateGroupMembershipParams {
    /// The id of the tenant.
    pub id: String,
    /// The id of the group.
    pub group_id: String
}

impl CreateGroupMembershipParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String, group_id: String) -> Self {
        Self { id, group_id }
    }
}

/// struct for passing parameters to the method [`create_tenant`]
#[derive(Clone, Debug, Default)]
pub struct CreateTenantParams {
    pub tenant_dto: Option<models::TenantDto>
}

/// struct for passing parameters to the method [`create_user_membership`]
#[derive(Clone, Debug)]
pub struct CreateUserMembershipParams {
    /// The id of the tenant.
    pub id: String,
    /// The id of the user.
    pub user_id: String
}

impl CreateUserMembershipParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String, user_id: String) -> Self {
        Self { id, user_id }
    }
}

/// struct for passing parameters to the method [`delete_group_membership`]
#[derive(Clone, Debug)]
pub struct DeleteGroupMembershipParams {
    /// The id of the tenant.
    pub id: String,
    /// The id of the group.
    pub group_id: String
}

impl DeleteGroupMembershipParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String, group_id: String) -> Self {
        Self { id, group_id }
    }
}

/// struct for passing parameters to the method [`delete_tenant`]
#[derive(Clone, Debug)]
pub struct DeleteTenantParams {
    /// The id of the tenant to be deleted.
    pub id: String
}

impl DeleteTenantParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`delete_user_membership`]
#[derive(Clone, Debug)]
pub struct DeleteUserMembershipParams {
    /// The id of the tenant.
    pub id: String,
    /// The id of the user.
    pub user_id: String
}

impl DeleteUserMembershipParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String, user_id: String) -> Self {
        Self { id, user_id }
    }
}

/// struct for passing parameters to the method [`get_tenant`]
#[derive(Clone, Debug)]
pub struct GetTenantParams {
    /// The id of the tenant to be retrieved.
    pub id: String
}

impl GetTenantParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_tenant_count`]
#[derive(Clone, Debug, Default)]
pub struct GetTenantCountParams {
    /// Filter by the id of the tenant.
    pub id: Option<String>,
    /// Filter by the name of the tenant.
    pub name: Option<String>,
    /// Filter by the name that the parameter is a substring of.
    pub name_like: Option<String>,
    /// Select only tenants where the given user is a member of.
    pub user_member: Option<String>,
    /// Select only tenants where the given group is a member of.
    pub group_member: Option<String>,
    /// Select only tenants where the user or one of his groups is a member of. Can only be used in combination with the `userMember` parameter. Value may only be `true`, as `false` is the default behavior.
    pub including_groups_of_user: Option<bool>
}

/// struct for passing parameters to the method [`query_tenants`]
#[derive(Clone, Debug, Default)]
pub struct QueryTenantsParams {
    /// Sort the results lexicographically by a given criterion. Must be used in conjunction with the sortOrder parameter.
    pub sort_by: Option<String>,
    /// Sort the results in a given order. Values may be asc for ascending order or desc for descending order. Must be used in conjunction with the sortBy parameter.
    pub sort_order: Option<String>,
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>,
    /// Filter by the id of the tenant.
    pub id: Option<String>,
    /// Filter by the name of the tenant.
    pub name: Option<String>,
    /// Filter by the name that the parameter is a substring of.
    pub name_like: Option<String>,
    /// Select only tenants where the given user is a member of.
    pub user_member: Option<String>,
    /// Select only tenants where the given group is a member of.
    pub group_member: Option<String>,
    /// Select only tenants where the user or one of his groups is a member of. Can only be used in combination with the `userMember` parameter. Value may only be `true`, as `false` is the default behavior.
    pub including_groups_of_user: Option<bool>
}

/// struct for passing parameters to the method [`update_tenant`]
#[derive(Clone, Debug)]
pub struct UpdateTenantParams {
    /// The id of the tenant.
    pub id: String,
    pub tenant_dto: Option<models::TenantDto>
}

impl UpdateTenantParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, tenant_dto: None }
    }
}


/// struct for typed errors of method [`available_tenant_group_members_operations`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum AvailableTenantGroupMembersOperationsError {
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`available_tenant_instance_operations`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum AvailableTenantInstanceOperationsError {
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`available_tenant_resource_operations`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum AvailableTenantResourceOperationsError {
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`available_tenant_user_members_operations`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum AvailableTenantUserMembersOperationsError {
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`create_group_membership`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum CreateGroupMembershipError {
    Status403(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`create_tenant`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum CreateTenantError {
    Status403(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`create_user_membership`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum CreateUserMembershipError {
    Status403(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`delete_group_membership`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteGroupMembershipError {
    Status403(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`delete_tenant`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteTenantError {
    Status403(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`delete_user_membership`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteUserMembershipError {
    Status403(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_tenant`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetTenantError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_tenant_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetTenantCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_tenants`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryTenantsError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`update_tenant`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum UpdateTenantError {
    Status403(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// The OPTIONS request allows checking for the set of available operations that the currently authenticated user can perform on the resource. If the user can perform an operation or not may depend on various things, including the users authorizations to interact with this resource and the internal configuration of the process engine.
pub async fn available_tenant_group_members_operations(configuration: &configuration::Configuration, params: AvailableTenantGroupMembersOperationsParams) -> Result<models::ResourceOptionsDto, Error<AvailableTenantGroupMembersOperationsError>> {

    let uri_str = format!("{}/tenant/{id}/group-members", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::OPTIONS, &uri_str);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ResourceOptionsDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ResourceOptionsDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// The `/tenant` resource supports two custom OPTIONS requests, one for the resource as such and this one for individual tenant instances. The OPTIONS request allows checking for the set of available operations that the currently authenticated user can perform on the `/tenant/{id}` resource. If the user can perform an operation or not may depend on various things, including the users authorizations to interact with this resource and the internal configuration of the process engine.
pub async fn available_tenant_instance_operations(configuration: &configuration::Configuration, params: AvailableTenantInstanceOperationsParams) -> Result<models::ResourceOptionsDto, Error<AvailableTenantInstanceOperationsError>> {

    let uri_str = format!("{}/tenant/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::OPTIONS, &uri_str);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ResourceOptionsDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ResourceOptionsDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// The `/tenant` resource supports two custom OPTIONS requests, this one for the resource as such and one for individual tenant instances. The OPTIONS request allows checking for the set of available operations that the currently authenticated user can perform on the `/tenant` resource. If the user can perform an operation or not may depend on various things, including the users authorizations to interact with this resource and the internal configuration of the process engine.
pub async fn available_tenant_resource_operations(configuration: &configuration::Configuration) -> Result<models::ResourceOptionsDto, Error<AvailableTenantResourceOperationsError>> {

    let uri_str = format!("{}/tenant", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::OPTIONS, &uri_str);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ResourceOptionsDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ResourceOptionsDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// The OPTIONS request allows checking for the set of available operations that the currently authenticated user can perform on the resource. If the user can perform an operation or not may depend on various things, including the users authorizations to interact with this resource and the internal configuration of the process engine.
pub async fn available_tenant_user_members_operations(configuration: &configuration::Configuration, params: AvailableTenantUserMembersOperationsParams) -> Result<models::ResourceOptionsDto, Error<AvailableTenantUserMembersOperationsError>> {

    let uri_str = format!("{}/tenant/{id}/user-members", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::OPTIONS, &uri_str);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ResourceOptionsDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ResourceOptionsDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Creates a membership between a tenant and a group.
pub async fn create_group_membership(configuration: &configuration::Configuration, params: CreateGroupMembershipParams) -> Result<(), Error<CreateGroupMembershipError>> {

    let uri_str = format!("{}/tenant/{id}/group-members/{groupId}", configuration.base_path, id=crate::apis::path_segment(&params.id)?, groupId=crate::apis::path_segment(&params.group_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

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

/// Create a new tenant.
pub async fn create_tenant(configuration: &configuration::Configuration, params: CreateTenantParams) -> Result<(), Error<CreateTenantError>> {

    let uri_str = format!("{}/tenant/create", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.tenant_dto);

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

/// Creates a membership between a tenant and an user.
pub async fn create_user_membership(configuration: &configuration::Configuration, params: CreateUserMembershipParams) -> Result<(), Error<CreateUserMembershipError>> {

    let uri_str = format!("{}/tenant/{id}/user-members/{userId}", configuration.base_path, id=crate::apis::path_segment(&params.id)?, userId=crate::apis::path_segment(&params.user_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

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

/// Deletes a membership between a tenant and a group.
pub async fn delete_group_membership(configuration: &configuration::Configuration, params: DeleteGroupMembershipParams) -> Result<(), Error<DeleteGroupMembershipError>> {

    let uri_str = format!("{}/tenant/{id}/group-members/{groupId}", configuration.base_path, id=crate::apis::path_segment(&params.id)?, groupId=crate::apis::path_segment(&params.group_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::DELETE, &uri_str);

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

/// Deletes a tenant by id.
pub async fn delete_tenant(configuration: &configuration::Configuration, params: DeleteTenantParams) -> Result<(), Error<DeleteTenantError>> {

    let uri_str = format!("{}/tenant/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::DELETE, &uri_str);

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

/// Deletes a membership between a tenant and an user.
pub async fn delete_user_membership(configuration: &configuration::Configuration, params: DeleteUserMembershipParams) -> Result<(), Error<DeleteUserMembershipError>> {

    let uri_str = format!("{}/tenant/{id}/user-members/{userId}", configuration.base_path, id=crate::apis::path_segment(&params.id)?, userId=crate::apis::path_segment(&params.user_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::DELETE, &uri_str);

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

/// Retrieves a tenant.
pub async fn get_tenant(configuration: &configuration::Configuration, params: GetTenantParams) -> Result<models::TenantDto, Error<GetTenantError>> {

    let uri_str = format!("{}/tenant/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::TenantDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::TenantDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Query for tenants using a list of parameters and retrieves the count.
pub async fn get_tenant_count(configuration: &configuration::Configuration, params: GetTenantCountParams) -> Result<models::CountResultDto, Error<GetTenantCountError>> {

    let uri_str = format!("{}/tenant/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.id {
        req_builder = req_builder.query(&[("id", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.name {
        req_builder = req_builder.query(&[("name", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.name_like {
        req_builder = req_builder.query(&[("nameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.user_member {
        req_builder = req_builder.query(&[("userMember", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.group_member {
        req_builder = req_builder.query(&[("groupMember", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.including_groups_of_user {
        req_builder = req_builder.query(&[("includingGroupsOfUser", &param_value.to_string())]);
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

/// Query for a list of tenants using a list of parameters. The size of the result set can be retrieved by using the [Get Tenant Count](#tag/Tenant/operation/getTenantCount) method.
pub async fn query_tenants(configuration: &configuration::Configuration, params: QueryTenantsParams) -> Result<Vec<models::TenantDto>, Error<QueryTenantsError>> {

    let uri_str = format!("{}/tenant", configuration.base_path);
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
    if let Some(ref param_value) = params.id {
        req_builder = req_builder.query(&[("id", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.name {
        req_builder = req_builder.query(&[("name", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.name_like {
        req_builder = req_builder.query(&[("nameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.user_member {
        req_builder = req_builder.query(&[("userMember", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.group_member {
        req_builder = req_builder.query(&[("groupMember", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.including_groups_of_user {
        req_builder = req_builder.query(&[("includingGroupsOfUser", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::TenantDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::TenantDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Updates a given tenant.
pub async fn update_tenant(configuration: &configuration::Configuration, params: UpdateTenantParams) -> Result<(), Error<UpdateTenantError>> {

    let uri_str = format!("{}/tenant/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.tenant_dto);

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


impl crate::error::ErrorEntity for AvailableTenantGroupMembersOperationsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for AvailableTenantInstanceOperationsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for AvailableTenantResourceOperationsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for AvailableTenantUserMembersOperationsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for CreateGroupMembershipError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            403 => crate::http::parse_model(body).ok().map(Self::Status403),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for CreateTenantError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            403 => crate::http::parse_model(body).ok().map(Self::Status403),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for CreateUserMembershipError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            403 => crate::http::parse_model(body).ok().map(Self::Status403),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for DeleteGroupMembershipError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            403 => crate::http::parse_model(body).ok().map(Self::Status403),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for DeleteTenantError {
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

impl crate::error::ErrorEntity for DeleteUserMembershipError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            403 => crate::http::parse_model(body).ok().map(Self::Status403),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetTenantError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetTenantCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryTenantsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for UpdateTenantError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            403 => crate::http::parse_model(body).ok().map(Self::Status403),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}
