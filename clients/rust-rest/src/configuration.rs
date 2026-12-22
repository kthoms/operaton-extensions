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

//! The configuration every call takes: where the engine is, how to authenticate, the deadline.
//! Nothing secret is ever part of an error message or of `Debug` output.

use std::error;
use std::fmt;
use std::time::{Duration, Instant};

use crate::constants::{DEFAULT_BASE_URL, DEFAULT_TIMEOUT};

/// A user name and a password.
pub type BasicAuth = (String, Option<String>);

/// The configuration is invalid. The message never repeats a secret.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ConfigurationError(String);

impl fmt::Display for ConfigurationError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.0)
    }
}

impl error::Error for ConfigurationError {}

impl ConfigurationError {
    fn new(message: &str) -> Self {
        ConfigurationError(message.to_owned())
    }
}

/// Where the engine is and how to talk to it. Build one with [`Configuration::builder`]. The
/// fields are public; what the builder refuses (basic and bearer together, a user without a
/// password, an empty or malformed token) is refused again when a call is made.
#[derive(Clone)]
pub struct Configuration {
    /// The REST root without a trailing slash, for example `http://localhost:8080/engine-rest`; a
    /// named engine is `.../engine-rest/engine/<name>`.
    pub base_path: String,
    /// The `User-Agent` of every call.
    pub user_agent: Option<String>,
    /// The HTTP client, shared by all calls.
    pub client: reqwest::Client,
    /// HTTP basic authentication; both parts are required.
    pub basic_auth: Option<BasicAuth>,
    /// A bearer token, sent as `Authorization: Bearer <token>`.
    pub bearer_access_token: Option<String>,
    /// The deadline of every call, answer included; `None` for none.
    pub timeout: Option<Duration>,
}

impl fmt::Debug for Configuration {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("Configuration")
            .field("base_path", &self.base_path)
            .field("user_agent", &self.user_agent)
            .field("client", &self.client)
            .field(
                "basic_auth",
                &self
                    .basic_auth
                    .as_ref()
                    .map(|(user, _)| (user, "[REDACTED]")),
            )
            .field(
                "bearer_access_token",
                &self.bearer_access_token.as_ref().map(|_| "[REDACTED]"),
            )
            .field("timeout", &self.timeout)
            .finish()
    }
}

/// The checks that hold for the fields of a configuration at the moment of a call.
pub(crate) fn check_credentials(
    basic: &Option<BasicAuth>,
    bearer: &Option<String>,
) -> Result<(), ConfigurationError> {
    if basic.is_some() && bearer.is_some() {
        return Err(ConfigurationError::new(
            "basic authentication and a bearer token cannot be used together",
        ));
    }
    if let Some((user, password)) = basic {
        if user.is_empty() || password.as_deref().is_none_or(str::is_empty) {
            return Err(ConfigurationError::new(
                "basic authentication needs a user name and a password, both not empty",
            ));
        }
    }
    if let Some(token) = bearer {
        if token.is_empty() {
            return Err(ConfigurationError::new("the bearer token is empty"));
        }
        if token.bytes().any(|b| !(0x21..=0x7e).contains(&b)) {
            return Err(ConfigurationError::new(
                "the bearer token has a character that is not printable ASCII (a line break, a space, a non-ASCII letter)",
            ));
        }
    }
    Ok(())
}

impl Configuration {
    /// A configuration for the engine at `base_url`, without authentication, with the default
    /// timeout.
    pub fn new(base_url: impl Into<String>) -> Result<Configuration, ConfigurationError> {
        Configuration::builder().base_url(base_url).build()
    }

    /// The builder; without options it describes an engine at [`DEFAULT_BASE_URL`].
    pub fn builder() -> ConfigurationBuilder {
        ConfigurationBuilder::default()
    }
}

/// Builds a [`Configuration`].
#[derive(Clone)]
pub struct ConfigurationBuilder {
    base_url: String,
    user_agent: Option<String>,
    client: Option<reqwest::Client>,
    basic_auth: Option<BasicAuth>,
    bearer_token: Option<String>,
    timeout: Option<Duration>,
}

impl fmt::Debug for ConfigurationBuilder {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("ConfigurationBuilder")
            .field(
                "basic_auth",
                &self
                    .basic_auth
                    .as_ref()
                    .map(|(user, _)| (user, "[REDACTED]")),
            )
            .field(
                "bearer_token",
                &self.bearer_token.as_ref().map(|_| "[REDACTED]"),
            )
            .field("timeout", &self.timeout)
            .finish_non_exhaustive()
    }
}

impl Default for ConfigurationBuilder {
    fn default() -> Self {
        ConfigurationBuilder {
            base_url: DEFAULT_BASE_URL.to_owned(),
            user_agent: Some(
                concat!("operaton-rest-client/", env!("CARGO_PKG_VERSION")).to_owned(),
            ),
            client: None,
            basic_auth: None,
            bearer_token: None,
            timeout: Some(DEFAULT_TIMEOUT),
        }
    }
}

impl ConfigurationBuilder {
    /// The REST root of the engine; an http or https URL without user info, query and fragment
    /// (credentials have their own options).
    pub fn base_url(mut self, base_url: impl Into<String>) -> Self {
        self.base_url = base_url.into();
        self
    }

    /// HTTP basic authentication (sent as UTF-8). Not together with
    /// [`bearer_token`](Self::bearer_token); neither part may be empty.
    pub fn basic_auth(mut self, user: impl Into<String>, password: impl Into<String>) -> Self {
        self.basic_auth = Some((user.into(), Some(password.into())));
        self
    }

    /// A bearer token, for example behind a gateway. Not together with
    /// [`basic_auth`](Self::basic_auth).
    pub fn bearer_token(mut self, token: impl Into<String>) -> Self {
        self.bearer_token = Some(token.into());
        self
    }

    /// The deadline of every call, answer included (default [`DEFAULT_TIMEOUT`]). Must be above
    /// zero and representable as a point in time; [`no_timeout`](Self::no_timeout) is for none.
    pub fn timeout(mut self, timeout: Duration) -> Self {
        self.timeout = Some(timeout);
        self
    }

    /// No deadline.
    pub fn no_timeout(mut self) -> Self {
        self.timeout = None;
        self
    }

    /// Uses this HTTP client (proxy, root certificates, connection pool) instead of a new one. The
    /// new one **does not follow redirects**; with your own client, redirects are what you set it
    /// to, and a 3xx is a success to the generated code unless the client stops at it.
    pub fn client(mut self, client: reqwest::Client) -> Self {
        self.client = Some(client);
        self
    }

    /// The `User-Agent` of every call.
    pub fn user_agent(mut self, user_agent: impl Into<String>) -> Self {
        self.user_agent = Some(user_agent.into());
        self
    }

    /// Checks the options and builds the configuration.
    pub fn build(self) -> Result<Configuration, ConfigurationError> {
        // none of the messages repeats the URL: it may carry a secret
        let url = reqwest::Url::parse(&self.base_url)
            .map_err(|_| ConfigurationError::new("the base URL is not a valid URL"))?;
        if url.scheme() != "http" && url.scheme() != "https" {
            return Err(ConfigurationError::new(
                "the base URL must be an http or https URL",
            ));
        }
        if !url.username().is_empty() || url.password().is_some() {
            return Err(ConfigurationError::new(
                "the base URL has user info: use basic_auth() for credentials",
            ));
        }
        if url.query().is_some() || url.fragment().is_some() {
            return Err(ConfigurationError::new(
                "the base URL has a query or a fragment",
            ));
        }
        check_credentials(&self.basic_auth, &self.bearer_token)?;
        if let Some(timeout) = self.timeout {
            if timeout.is_zero() {
                return Err(ConfigurationError::new(
                    "the timeout is zero: use no_timeout() for none",
                ));
            }
            if Instant::now().checked_add(timeout).is_none() {
                return Err(ConfigurationError::new(
                    "the timeout is too long to be a point in time",
                ));
            }
        }
        let client = match self.client {
            Some(client) => client,
            None => reqwest::Client::builder()
                .redirect(reqwest::redirect::Policy::none())
                .build()
                .map_err(|e| {
                    ConfigurationError(format!("the HTTP client cannot be created: {e}"))
                })?,
        };
        Ok(Configuration {
            base_path: self.base_url.trim_end_matches('/').to_owned(),
            user_agent: self.user_agent,
            client,
            basic_auth: self.basic_auth,
            bearer_access_token: self.bearer_token,
            timeout: self.timeout,
        })
    }
}
