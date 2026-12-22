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
    /// <summary>Returns the name, or refuses an empty one or one with a control character or a double quote. Spaces, umlauts, apostrophes and other characters arrive unchanged; a double quote is refused.</summary>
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

        if (name.Contains('"', StringComparison.Ordinal))
        {
            throw new ArgumentException("the file name has a double quote: the multipart header of a file name cannot carry one without it arriving as another name; rename the file", nameof(name));
        }

        return name;
    }

    private sealed class Start(long position)
    {
        internal long Position { get; } = position;
    }

    private static readonly System.Runtime.CompilerServices.ConditionalWeakTable<FileParameter, Start> Starts = new();

    /// <summary>
    /// The stream of a file for one request. A file can be sent as often as it is used: a seekable stream is rewound to where it was the
    /// first time; one that cannot be rewound is refused the second time, loudly, instead of sending an empty file.
    /// </summary>
    internal static Stream ContentForSend(FileParameter file)
    {
        var stream = file.Content;
        lock (Starts)
        {
            if (!Starts.TryGetValue(file, out var start))
            {
                Starts.Add(file, new Start(stream.CanSeek ? stream.Position : -1));
                return stream;
            }

            if (start.Position < 0 || !stream.CanSeek)
            {
                throw new InvalidOperationException("the file '" + file.Name + "' was sent before and its stream cannot be rewound: create the file again (OperatonFile.FromBytes, FromText, FromPath) for every call");
            }

            stream.Position = start.Position;
            return stream;
        }
    }

    /// <summary>A file from memory.</summary>
    public static FileParameter FromBytes(string name, byte[] content, string contentType = "application/octet-stream")
    {
        ArgumentNullException.ThrowIfNull(content);
        return new FileParameter(RequireName(name), contentType, new MemoryStream(content, writable: false));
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
