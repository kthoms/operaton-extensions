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
    /// Returns the name, or refuses one the engine would store under another name: an empty or blank one (white space only), one with a leading or trailing
    /// ASCII space (the engine cuts it off; other Unicode spaces are kept by the engine and accepted here), one that ends in a backslash (it arrives as text of the header), one with a control character, a lone surrogate or a
    /// double quote. Inner spaces, umlauts, apostrophes, semicolons, slashes and other backslashes arrive unchanged.
    /// </summary>
    public static string RequireName(string? name)
    {
        if (name is null || name.All(c => c == ' '))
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

        // the ASCII space only (other ASCII white space is a control character, refused above): the engine keeps a name that starts or ends with
        // another Unicode space, a no-break space or an ideographic space, unchanged
        if (name[0] == ' ' || name[^1] == ' ')
        {
            throw new ArgumentException("the file name starts or ends with a space: the engine cuts it off and keeps another name; rename the file", nameof(name));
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

    /// <summary>
    /// A file from a stream, read asynchronously from its position to its end, under the <paramref name="cancellationToken"/> of the caller (the
    /// constructors of <see cref="FileParameter"/> read synchronously and outside any timeout; use this one for a stream that allows only
    /// asynchronous reads, such as a request body of ASP.NET Core, or one that can stall). The stream is read once and left open. The whole
    /// file is held in memory: about twice its size while it is read from a stream that cannot seek.
    /// </summary>
    /// <param name="name">The name the engine keeps as the name of the resource.</param>
    /// <param name="content">The stream.</param>
    /// <param name="contentType">The media type, with parameters if it has some.</param>
    /// <param name="cancellationToken">Cancels the read.</param>
    /// <returns>The file.</returns>
    public static Task<FileParameter> FromStreamAsync(string name, Stream content, string contentType = "application/octet-stream", CancellationToken cancellationToken = default) =>
        FileParameter.CreateAsync(name, contentType, content, cancellationToken);

    /// <summary>A file from disk, under its file name without the folder; it is read completely here, outside any timeout.</summary>
    public static FileParameter FromPath(string path)
    {
        ArgumentException.ThrowIfNullOrEmpty(path);
        var name = Path.GetFileName(path);
        _ = RequireName(name); // before the file is read
        return FileParameter.Own(name, "application/octet-stream", File.ReadAllBytes(path));
    }
}
