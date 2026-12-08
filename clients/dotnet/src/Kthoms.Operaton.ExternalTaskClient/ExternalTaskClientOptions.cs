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

using System;
using System.Globalization;

namespace Kthoms.Operaton.ExternalTaskClient;

/// <summary>Delay after consecutive failed fetches: <c>Initial * Factor^(failures-1)</c>, at most <see cref="Max"/>. A successful fetch resets it.</summary>
public sealed class BackoffOptions
{
    public TimeSpan Initial { get; init; } = TimeSpan.FromMilliseconds(500);

    public TimeSpan Max { get; init; } = TimeSpan.FromSeconds(60);

    public double Factor { get; init; } = 2.0;

    internal TimeSpan DelayAfter(int consecutiveFailures)
    {
        var millis = Initial.TotalMilliseconds * Math.Pow(Factor, Math.Max(consecutiveFailures - 1, 0));
        return TimeSpan.FromMilliseconds(Math.Min(millis, Max.TotalMilliseconds));
    }

    internal void Validate()
    {
        if (Initial <= TimeSpan.Zero)
        {
            throw new ArgumentOutOfRangeException(nameof(Initial), Initial, "the initial back-off must be positive");
        }

        if (Max < Initial)
        {
            throw new ArgumentOutOfRangeException(nameof(Max), Max, "the maximum back-off must not be below the initial one");
        }

        if (double.IsNaN(Factor) || Factor < 1.0)
        {
            throw new ArgumentOutOfRangeException(nameof(Factor), Factor, "the back-off factor must be at least 1");
        }
    }
}

/// <summary>Configuration of an <see cref="ExternalTaskClient"/>.</summary>
public sealed class ExternalTaskClientOptions
{
    private static int workerCounter;

    /// <summary>REST root of the engine, for example <c>http://localhost:8080/engine-rest</c>.</summary>
    public required Uri BaseUrl { get; init; }

    /// <summary>Authentication; <c>null</c> sends none.</summary>
    public ClientAuth? Authentication { get; init; }

    /// <summary>Lock owner; unique per worker process. Generated (host, process id, counter) when not set.</summary>
    public string WorkerId { get; init; } = GenerateWorkerId();

    /// <summary>Tasks per fetch and handlers running at once (1 to 10000). A fetch never asks for more than the free slots.</summary>
    public int MaxTasks { get; init; } = 10;

    /// <summary>Default lock duration (per subscription: <see cref="SubscriptionOptions.LockDuration"/>).</summary>
    public TimeSpan LockDuration { get; init; } = TimeSpan.FromSeconds(30);

    /// <summary>Long polling timeout; zero disables long polling (the client pauses <see cref="Backoff"/>.Initial between empty polls).</summary>
    public TimeSpan AsyncResponseTimeout { get; init; } = TimeSpan.FromSeconds(30);

    /// <summary>Fetch tasks by priority.</summary>
    public bool UsePriority { get; init; } = true;

    public BackoffOptions Backoff { get; init; } = new();

    /// <summary>Retries assumed for a task that has none yet when it fails.</summary>
    public int DefaultRetries { get; init; } = 3;

    /// <summary>Delay before a failed task can be fetched again.</summary>
    public TimeSpan RetryTimeout { get; init; } = TimeSpan.FromSeconds(10);

    /// <summary>Timeout of a request; a long poll gets this plus <see cref="AsyncResponseTimeout"/>.</summary>
    public TimeSpan RequestTimeout { get; init; } = TimeSpan.FromSeconds(30);

    /// <summary>How long <see cref="ExternalTaskClient.StopAsync"/> waits for running handlers.</summary>
    public TimeSpan ShutdownTimeout { get; init; } = TimeSpan.FromSeconds(60);

    internal void Validate()
    {
        if (BaseUrl is null || !BaseUrl.IsAbsoluteUri || (BaseUrl.Scheme != Uri.UriSchemeHttp && BaseUrl.Scheme != Uri.UriSchemeHttps))
        {
            throw new ArgumentException("BaseUrl must be an absolute http or https URL", nameof(BaseUrl));
        }

        if (string.IsNullOrWhiteSpace(WorkerId))
        {
            throw new ArgumentException("WorkerId must not be empty", nameof(WorkerId));
        }

        if (MaxTasks is < 1 or > 10000)
        {
            throw new ArgumentOutOfRangeException(nameof(MaxTasks), MaxTasks, "MaxTasks must be between 1 and 10000");
        }

        RequirePositive(LockDuration, nameof(LockDuration));
        RequirePositive(RequestTimeout, nameof(RequestTimeout));
        RequirePositive(ShutdownTimeout, nameof(ShutdownTimeout));
        if (AsyncResponseTimeout < TimeSpan.Zero)
        {
            throw new ArgumentOutOfRangeException(nameof(AsyncResponseTimeout), AsyncResponseTimeout, "must not be negative");
        }

        if (RetryTimeout < TimeSpan.Zero)
        {
            throw new ArgumentOutOfRangeException(nameof(RetryTimeout), RetryTimeout, "must not be negative");
        }

        if (DefaultRetries < 1)
        {
            throw new ArgumentOutOfRangeException(nameof(DefaultRetries), DefaultRetries, "DefaultRetries must be at least 1");
        }

        ArgumentNullException.ThrowIfNull(Backoff);
        Backoff.Validate();
    }

    private static void RequirePositive(TimeSpan value, string name)
    {
        if (value <= TimeSpan.Zero)
        {
            throw new ArgumentOutOfRangeException(name, value, "must be positive");
        }
    }

    private static string GenerateWorkerId()
    {
        var n = System.Threading.Interlocked.Increment(ref workerCounter);
        return string.Create(CultureInfo.InvariantCulture, $"operaton-dotnet-{Environment.MachineName}-{Environment.ProcessId}-{n}-{Guid.NewGuid().ToString("N")[..8]}");
    }
}
