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

internal static class OperatonPath
{
    /// <summary>
    /// One path segment: percent-encoded, so that a slash, a space, a percent sign, <c>?</c> or <c>#</c> stays in the segment.
    /// An empty value, <c>.</c> and <c>..</c> are refused: HTTP stacks normalise them away, so that
    /// <c>/process-instance/1/variables/..</c> becomes <c>/process-instance/1/</c>, another operation.
    /// </summary>
    internal static string Segment(string name, string? value)
    {
        if (string.IsNullOrEmpty(value))
        {
            throw new ArgumentException("the path parameter '" + name + "' is empty", name);
        }

        if (value is "." or "..")
        {
            throw new ArgumentException("the path parameter '" + name + "' is a dot segment ('.' or '..'), which HTTP stacks resolve into another URL", name);
        }

        OperatonText.RequireWellFormed(value, "path parameter '" + name + "'");
        return Uri.EscapeDataString(value);
    }
}
