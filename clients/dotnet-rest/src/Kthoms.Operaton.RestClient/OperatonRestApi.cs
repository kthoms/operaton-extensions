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

namespace Kthoms.Operaton.RestClient;

/// <summary>What this client declares about the Operaton REST API.</summary>
public static class OperatonRestApi
{
    /// <summary>The version of the REST API the client is generated from (the Operaton release of the OpenAPI document).</summary>
    public const string Version = "2.2.3";

    /// <summary>The Operaton minor versions the integration tests run against, newest first.</summary>
    public static IReadOnlyList<string> CompatibleOperatonMinors { get; } = new[] { "2.2", "2.1", "2.0", "1.1", "1.0" };

    /// <summary>The REST root of an engine started with the Operaton image.</summary>
    public const string DefaultBaseUrl = "http://localhost:8080/engine-rest";

    /// <summary>The deadline of every call, answer included.</summary>
    public static readonly TimeSpan DefaultTimeout = TimeSpan.FromSeconds(30);

    internal static TimeSpan RequireTimeout(TimeSpan timeout)
    {
        if (timeout == System.Threading.Timeout.InfiniteTimeSpan)
        {
            return TimeSpan.Zero;
        }

        if (timeout < TimeSpan.Zero || timeout.TotalMilliseconds > int.MaxValue)
        {
            throw new ArgumentOutOfRangeException(
                nameof(timeout),
                "the timeout must be between zero (no deadline) and " + int.MaxValue + " milliseconds (about 24 days)");
        }

        return timeout;
    }
}
