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

using Kthoms.Operaton.RestClient.Client;

namespace Kthoms.Operaton.RestClient;

/// <summary>Files for an upload, with the name the engine keeps (the name of the deployed resource).</summary>
public static class OperatonFile
{
    /// <summary>
    /// Returns the name, or refuses one the engine would store under another name: an empty or blank one, one with a leading or trailing
    /// blank (the engine cuts it off), one that ends in a backslash (it arrives as text of the header), one with a control character, a lone surrogate or a
    /// double quote. Inner spaces, umlauts, apostrophes, semicolons, slashes and other backslashes arrive unchanged.
    /// </summary>
    public static string RequireName(string? name)
    {
        if (string.IsNullOrWhiteSpace(name))
        {
            throw new ArgumentException("an uploaded file needs a name: the engine keeps it as the name of the resource", nameof(name));
        }

        if (name.Any(char.IsControl))
        {
            throw new ArgumentException("the file name has a control character (a tab, a line break, NUL, ...): it would reach the engine as another name, or break the request", nameof(name));
        }

        try
        {
            _ = new System.Text.UTF8Encoding(false, true).GetBytes(name);
        }
        catch (System.Text.EncoderFallbackException)
        {
            throw new ArgumentException("the file name is not valid Unicode text (a lone surrogate) and cannot be sent as UTF-8; rename the file", nameof(name));
        }

        if (char.IsWhiteSpace(name[0]) || char.IsWhiteSpace(name[^1]))
        {
            throw new ArgumentException("the file name starts or ends with a blank: the engine cuts it off and keeps another name; rename the file", nameof(name));
        }

        if (name[^1] == '\\')
        {
            throw new ArgumentException("the file name ends in a backslash: in the multipart header it escapes the closing quote and the engine keeps another name; rename the file", nameof(name));
        }

        if (name.Contains('"', StringComparison.Ordinal))
        {
            throw new ArgumentException("the file name has a double quote: the multipart header of a file name cannot carry one without it arriving as another name; rename the file", nameof(name));
        }

        return name;
    }

    /// <summary>A file from memory.</summary>
    public static FileParameter FromBytes(string name, byte[] content, string contentType = "application/octet-stream")
    {
        ArgumentNullException.ThrowIfNull(content);
        return new FileParameter(name, contentType, content);
    }

    /// <summary>A text file from memory, UTF-8 without a byte order mark.</summary>
    public static FileParameter FromText(string name, string content, string contentType = "text/plain")
    {
        ArgumentNullException.ThrowIfNull(content);
        return FromBytes(name, new System.Text.UTF8Encoding(false).GetBytes(content), contentType);
    }

    /// <summary>A file from disk, under its file name without the folder; it is read completely here.</summary>
    public static FileParameter FromPath(string path)
    {
        ArgumentException.ThrowIfNullOrEmpty(path);
        return FromBytes(Path.GetFileName(path), File.ReadAllBytes(path));
    }
}
