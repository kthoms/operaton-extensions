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

//! Client for the whole [Operaton](https://operaton.org) REST API, generated from its OpenAPI
//! document (the REST API of Operaton [`OPERATON_REST_API_VERSION`], which is the same in
//! [`COMPATIBLE_OPERATON_MINORS`]), with what the generator gets wrong for Operaton fixed: dates,
//! bearer tokens, uploads, error bodies, redirects and timeouts.
//!
//! Every operation is a function in a module of [`apis`] (one per tag of the API) that takes a
//! [`Configuration`] first; the models are in [`models`].
//!
//! ```no_run
//! use operaton_rest_client::{apis::version_api, Configuration};
//!
//! # async fn run() -> Result<(), Box<dyn std::error::Error>> {
//! let configuration = Configuration::new("http://localhost:8080/engine-rest")?;
//! let version = version_api::get_rest_api_version(&configuration).await?;
//! println!("{version:?}");
//! # Ok(())
//! # }
//! ```

//! A misspelled field of a request cannot be sent: the request models are structs, so the name is
//! checked by the compiler (`process_definition_ky` is not a field), where a plain JSON body would
//! be accepted and the unknown filter ignored by the engine:
//!
//! ```compile_fail,E0560
//! use operaton_rest_client::models::HistoricProcessInstanceQueryDto;
//!
//! let _ = HistoricProcessInstanceQueryDto {
//!     process_definition_ky: Some(Some("order".to_owned())),
//!     ..Default::default()
//! };
//! ```
//!
//! The same line with the right name compiles:
//!
//! ```
//! use operaton_rest_client::models::HistoricProcessInstanceQueryDto;
//!
//! let query = HistoricProcessInstanceQueryDto {
//!     process_definition_key: Some(Some("order".to_owned())),
//!     ..Default::default()
//! };
//! assert_eq!(query.process_definition_key, Some(Some("order".to_owned())));
//! ```

#![deny(missing_docs)]
#![deny(clippy::unwrap_used, clippy::expect_used)]
#![cfg_attr(test, allow(clippy::unwrap_used, clippy::expect_used))]

mod configuration;
mod constants;
pub mod dates;
mod error;
mod http;
mod strict;
mod upload;

// OpenAPI Generator's code: not formatted, not styled by clippy; the compiler still runs over it
#[rustfmt::skip]
#[allow(missing_docs, unused, clippy::all, rustdoc::all)]
mod output;

pub use configuration::{BasicAuth, Configuration, ConfigurationBuilder, ConfigurationError};
pub use constants::{
    COMPATIBLE_OPERATON_MINORS, DEFAULT_BASE_URL, DEFAULT_TIMEOUT, OPERATON_REST_API_VERSION,
};
pub use dates::{date_value, format_date, parse_date, DateError};
pub use error::{
    Error, ErrorEntity, PathParameterError, QueryParameterError, ResponseContent,
    UnreadableResponse,
};

// the crates whose types are in the signatures: the same versions as this crate uses
pub use output::{apis, models};
pub use upload::{Upload, UploadError};
pub use {chrono, reqwest, serde_json};
