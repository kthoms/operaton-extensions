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


namespace Kthoms.Operaton.RestClient.Tests;

/// <summary>
/// One collection, without parallelization, for every test that talks to the engine: they share one engine whose lists, counts and
/// definitions are global, so a test that lists or counts everything must not run while another one deploys or deletes. A new integration
/// class that is missing from it fails <c>EngineCollectionTests</c>.
/// </summary>
[CollectionDefinition(Name, DisableParallelization = true)]
public sealed class EngineCollection
{
    /// <summary>The name of the collection.</summary>
    public const string Name = "Engine";
}
