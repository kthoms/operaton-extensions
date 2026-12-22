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

/// <summary>The check of a base URL, for every way to build a client.</summary>
internal static class OperatonBaseUrl
{
    internal static string Validate(string? baseUrl)
    {
        // none of the messages shows the value: it may have been given with credentials
        if (baseUrl is not null && baseUrl != baseUrl.Trim())
        {
            throw new ArgumentException("the base URL has white space before or after it: the HTTP stack would silently drop it, and so would a copy of it into a file");
        }

        if (string.IsNullOrWhiteSpace(baseUrl) || !Uri.TryCreate(baseUrl, UriKind.Absolute, out var uri)
            || (uri.Scheme != Uri.UriSchemeHttp && uri.Scheme != Uri.UriSchemeHttps))
        {
            throw new ArgumentException("the base URL is not an absolute http or https URL");
        }

        if (uri.UserInfo.Length > 0 || baseUrl.Contains('@', StringComparison.Ordinal) && uri.Authority.Contains('@', StringComparison.Ordinal))
        {
            throw new ArgumentException("the base URL has user info (user:password@): use the Username and Password options instead");
        }

        if (baseUrl.Contains('?', StringComparison.Ordinal) || baseUrl.Contains('#', StringComparison.Ordinal))
        {
            throw new ArgumentException("the base URL has a query or a fragment: it is the REST root only");
        }

        return baseUrl.TrimEnd('/');
    }
}
