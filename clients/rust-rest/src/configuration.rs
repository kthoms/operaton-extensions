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
//!
//! A [`Configuration`] cannot be changed after it was built: its fields are private, and the
//! `with_*` methods return a checked copy. What `build()` checks therefore holds at every call.
//! Ported from the template `reqwest/configuration.mustache` of OpenAPI Generator 7.28.0 (Apache-2.0,
//! <https://github.com/OpenAPITools/openapi-generator>): the idea of a `Configuration` that every
//! call takes, changed heavily (immutable, checked, builder, no public fields); the code is written
//! here.

use std::error;
use std::fmt;
use std::sync::Arc;
use std::time::{Duration, Instant};

use crate::constants::{DEFAULT_BASE_URL, DEFAULT_TIMEOUT};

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

/// A user name and a password for HTTP basic authentication. The password does not show in the
/// `Debug` form.
#[derive(Clone, PartialEq, Eq)]
pub struct BasicAuth {
    user: String,
    password: String,
}

impl BasicAuth {
    /// The user name must not be empty and must not contain a colon (RFC 7617: a server would
    /// read another user); the password may be empty (it is valid), but it is required.
    pub fn new(
        user: impl Into<String>,
        password: impl Into<String>,
    ) -> Result<BasicAuth, ConfigurationError> {
        let (user, password) = (user.into(), password.into());
        if user.is_empty() {
            return Err(ConfigurationError::new(
                "basic authentication needs a user name, which is empty",
            ));
        }
        if user.contains(':') {
            return Err(ConfigurationError::new(
                "the user name of basic authentication must not contain a colon",
            ));
        }
        Ok(BasicAuth { user, password })
    }

    /// The user name.
    pub fn user(&self) -> &str {
        &self.user
    }

    pub(crate) fn password(&self) -> &str {
        &self.password
    }
}

impl fmt::Debug for BasicAuth {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("BasicAuth")
            .field("user", &self.user)
            .field("password", &"[REDACTED]")
            .finish()
    }
}

/// Where the engine is and how to talk to it. Build one with [`Configuration::builder`]; it is
/// cheap to clone and shares its connection pool with its clones. It is immutable: the `with_*`
/// methods return a changed, checked copy.
#[derive(Clone)]
#[non_exhaustive]
pub struct Configuration {
    pub(crate) base_path: String,
    pub(crate) user_agent: Option<String>,
    pub(crate) client: reqwest::Client,
    pub(crate) basic_auth: Option<BasicAuth>,
    pub(crate) bearer_access_token: Option<String>,
    pub(crate) timeout: Option<Duration>,
}

impl fmt::Debug for Configuration {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        // the HTTP client is not printed: its default headers may carry an API key
        f.debug_struct("Configuration")
            .field("base_path", &self.base_path)
            .field("user_agent", &self.user_agent)
            .field("basic_auth", &self.basic_auth)
            .field(
                "bearer_access_token",
                &self.bearer_access_token.as_ref().map(|_| "[REDACTED]"),
            )
            .field("timeout", &self.timeout)
            .finish_non_exhaustive()
    }
}

/// The REST root as it is kept: an http or https URL without user info, query and fragment,
/// without a trailing slash. No message repeats the URL: it may carry a secret.
fn check_base_url(base_url: &str) -> Result<String, ConfigurationError> {
    // the URL parser cleans up what it reads (white space at the ends, a line break, a backslash
    // as a slash), so the text that is kept must be the text that was checked
    if base_url
        .chars()
        .any(|c| c.is_whitespace() || c.is_control() || c == '\\')
    {
        return Err(ConfigurationError::new(
            "the base URL has white space, a control character or a backslash",
        ));
    }
    let url = reqwest::Url::parse(base_url)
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
    Ok(base_url.trim_end_matches('/').to_owned())
}

fn check_token(token: &str) -> Result<(), ConfigurationError> {
    if token.is_empty() {
        return Err(ConfigurationError::new("the bearer token is empty"));
    }
    if token.bytes().any(|b| !(0x21..=0x7e).contains(&b)) {
        return Err(ConfigurationError::new(
            "the bearer token has a character that is not printable ASCII (a line break, a space, a non-ASCII letter)",
        ));
    }
    Ok(())
}

fn check_timeout(timeout: Duration) -> Result<(), ConfigurationError> {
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
    Ok(())
}

/// The user agent is a header value. What the platform cannot send (a line break, a control
/// character, a non-ASCII letter: `HeaderValue` refuses them) and what the receiver would change
/// (a space or tab at either end is cut off as optional white space) is refused by name before
/// anything is sent. What works on the wire (an empty value, a tab inside) is not refused.
fn check_user_agent(user_agent: &str) -> Result<(), ConfigurationError> {
    if user_agent.trim_matches([' ', '\t']) != user_agent {
        return Err(ConfigurationError::new(
            "the user_agent has a space or tab at an end, which the receiver would cut off",
        ));
    }
    reqwest::header::HeaderValue::from_str(user_agent)
        .map(|_| ())
        .map_err(|_| {
            ConfigurationError::new(
                "the user_agent is not valid in a header (a line break, a control character or a non-ASCII character)",
            )
        })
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

    /// The REST root, without a trailing slash.
    pub fn base_url(&self) -> &str {
        &self.base_path
    }

    /// The deadline of every call; `None` for none.
    pub fn timeout(&self) -> Option<Duration> {
        self.timeout
    }

    /// The user name of basic authentication, when it is used.
    pub fn basic_user(&self) -> Option<&str> {
        self.basic_auth.as_ref().map(BasicAuth::user)
    }

    /// Whether a bearer token is used.
    pub fn has_bearer_token(&self) -> bool {
        self.bearer_access_token.is_some()
    }

    /// The HTTP client of this configuration, for a request of your own (a CSV report, several
    /// files in one deployment). It never follows redirects. The credentials of the configuration
    /// and its user agent are not added to what you send with it, **but the default headers that
    /// `client_builder` set are** (an API key, an `Authorization`): do not send a request of your own
    /// to another host with it when those headers carry a secret. Its deadline is the one that
    /// `client_builder` set, if any (the configuration's `timeout()` is only applied to the calls of
    /// this crate), so a request of your own has none unless you set `.timeout(...)` in
    /// `client_builder` or on the request.
    pub fn client(&self) -> &reqwest::Client {
        &self.client
    }

    /// A copy that uses HTTP basic authentication instead of what this one uses, sharing the
    /// connection pool. The way to give the same HTTP client other credentials.
    pub fn with_basic_auth(
        &self,
        user: impl Into<String>,
        password: impl Into<String>,
    ) -> Result<Configuration, ConfigurationError> {
        let mut copy = self.clone();
        copy.basic_auth = Some(BasicAuth::new(user, password)?);
        copy.bearer_access_token = None;
        Ok(copy)
    }

    /// A copy that uses this bearer token instead of what this one uses, sharing the connection
    /// pool. The way to renew an expired token.
    pub fn with_bearer_token(
        &self,
        token: impl Into<String>,
    ) -> Result<Configuration, ConfigurationError> {
        let token = token.into();
        check_token(&token)?;
        let mut copy = self.clone();
        copy.bearer_access_token = Some(token);
        copy.basic_auth = None;
        Ok(copy)
    }

    /// A copy without credentials.
    pub fn without_credentials(&self) -> Configuration {
        let mut copy = self.clone();
        copy.basic_auth = None;
        copy.bearer_access_token = None;
        copy
    }

    /// A copy with another deadline (above zero and representable as a point in time).
    pub fn with_timeout(&self, timeout: Duration) -> Result<Configuration, ConfigurationError> {
        check_timeout(timeout)?;
        let mut copy = self.clone();
        copy.timeout = Some(timeout);
        Ok(copy)
    }
}

type ClientSettings = Arc<dyn Fn(reqwest::ClientBuilder) -> reqwest::ClientBuilder + Send + Sync>;

/// Builds a [`Configuration`].
#[derive(Clone)]
pub struct ConfigurationBuilder {
    base_url: String,
    user_agent: Option<String>,
    client_settings: Option<ClientSettings>,
    basic_auth: Option<(String, String)>,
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
            client_settings: None,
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
    /// [`bearer_token`](Self::bearer_token); see [`BasicAuth::new`] for what is refused.
    pub fn basic_auth(mut self, user: impl Into<String>, password: impl Into<String>) -> Self {
        self.basic_auth = Some((user.into(), password.into()));
        self
    }

    /// A bearer token, for example behind a gateway. Not together with
    /// [`basic_auth`](Self::basic_auth). Printable ASCII without spaces.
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

    /// Changes the `reqwest::ClientBuilder` the configuration's HTTP client is built from: a
    /// proxy, root certificates, default headers (an API key for a gateway), pool settings. The
    /// redirect policy is set **after** your function runs and is never "follow": a 3xx is an error
    /// of the call, whatever you set. A `user_agent` set in the function has **no effect** on the
    /// calls of this crate (the one of [`user_agent`](Self::user_agent) is set on every request). A
    /// `timeout` set in it has no effect while the configuration has one (the default, or
    /// [`timeout`](Self::timeout)); after [`no_timeout`](Self::no_timeout) it is the deadline of the
    /// calls, and of every request of your own through `Configuration::client()`, which makes it
    /// the simplest way to give those a deadline. There is no way to pass a ready-made
    /// `reqwest::Client`, which could follow redirects; to give one client other credentials use the `with_*` methods of
    /// [`Configuration`].
    pub fn client_builder(
        mut self,
        settings: impl Fn(reqwest::ClientBuilder) -> reqwest::ClientBuilder + Send + Sync + 'static,
    ) -> Self {
        self.client_settings = Some(Arc::new(settings));
        self
    }

    /// The `User-Agent` of every call.
    pub fn user_agent(mut self, user_agent: impl Into<String>) -> Self {
        self.user_agent = Some(user_agent.into());
        self
    }

    /// Checks the options and builds the configuration.
    pub fn build(self) -> Result<Configuration, ConfigurationError> {
        let base_path = check_base_url(&self.base_url)?;
        let basic_auth = match self.basic_auth {
            Some((user, password)) => Some(BasicAuth::new(user, password)?),
            None => None,
        };
        if basic_auth.is_some() && self.bearer_token.is_some() {
            return Err(ConfigurationError::new(
                "basic authentication and a bearer token cannot be used together",
            ));
        }
        if let Some(token) = &self.bearer_token {
            check_token(token)?;
        }
        if let Some(timeout) = self.timeout {
            check_timeout(timeout)?;
        }
        if let Some(user_agent) = &self.user_agent {
            check_user_agent(user_agent)?;
        }
        let mut client = reqwest::Client::builder();
        if let Some(settings) = &self.client_settings {
            client = settings(client);
        }
        let client = client
            .redirect(reqwest::redirect::Policy::none())
            .build()
            .map_err(|e| ConfigurationError(format!("the HTTP client cannot be created: {e}")))?;
        Ok(Configuration {
            base_path,
            user_agent: self.user_agent,
            client,
            basic_auth,
            bearer_access_token: self.bearer_token,
            timeout: self.timeout,
        })
    }
}
