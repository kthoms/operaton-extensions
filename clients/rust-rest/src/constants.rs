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

//! What this client is generated from and verified with. A unit test compares both with the build.

use std::time::Duration;

/// The Operaton release whose REST API document (OpenAPI) this client is generated from.
pub const OPERATON_REST_API_VERSION: &str = "2.2.3";

/// The Operaton minor versions this client is verified against, each by an integration test run on
/// `operaton/operaton:<latest patch of the minor>`. The REST API did not change between them.
pub const COMPATIBLE_OPERATON_MINORS: [&str; 5] = ["1.0", "1.1", "2.0", "2.1", "2.2"];

/// The REST root of an engine started from the Operaton image on the local machine.
pub const DEFAULT_BASE_URL: &str = "http://localhost:8080/engine-rest";

/// The deadline of every call, the answer included, unless the configuration says otherwise.
pub const DEFAULT_TIMEOUT: Duration = Duration::from_secs(30);
