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

/// <summary>Checks of text that is sent: it must be valid Unicode, or it would arrive as another text.</summary>
internal static class OperatonText
{
    /// <summary>
    /// Refuses a lone surrogate (a half of a pair): encoded as UTF-8 it becomes U+FFFD, so <c>a\ud800</c> as a variable name would reach the
    /// engine as another name (and delete another variable). The value is not shown.
    /// </summary>
    internal static void RequireWellFormed(string? value, string what)
    {
        if (value is null)
        {
            return;
        }

        for (var i = 0; i < value.Length; i++)
        {
            if (char.IsHighSurrogate(value[i]) && i + 1 < value.Length && char.IsLowSurrogate(value[i + 1]))
            {
                i++;
            }
            else if (char.IsSurrogate(value[i]))
            {
                throw new ArgumentException("the " + what + " has a lone surrogate (it is not valid Unicode text) and would be sent as U+FFFD, a different text; the value is not shown");
            }
        }
    }
}
