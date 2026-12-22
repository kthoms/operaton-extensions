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


using System.Net.Http.Headers;
using System.Runtime.CompilerServices;

namespace Kthoms.Operaton.RestClient.Client;

/// <summary>
/// A file for an upload, or one the engine answered with. It owns its bytes: a stream is read completely, once, when the file is created
/// (by the constructors synchronously, outside the <c>Timeout</c> and any cancellation; <c>OperatonFile.FromStreamAsync</c> reads asynchronously
/// and can be cancelled), so a file can be sent as often as it is used, in parallel too, and nothing changes under a call that is running.
/// The source stream is left open and can be disposed as soon as the file exists.
/// </summary>
public class FileParameter
{
    // the streams taken by a file: a second file over the same stream would be empty, or silently another part of it
    private static readonly ConditionalWeakTable<Stream, object> Taken = new();

    private enum Owned
    {
        Yes,
    }

    private readonly byte[] bytes;
    private string name;
    private string contentType;
    private MediaTypeHeaderValue mediaType;

    /// <summary>A file from a file stream, under the file's name without the folder; the stream is read completely here.</summary>
    /// <param name="content">The stream of a file on disk; a stream without a file name cannot be uploaded.</param>
    public FileParameter(Stream content)
        : this(NameOf(content), "application/octet-stream", Take(NameOf(content), "application/octet-stream", content), Owned.Yes)
    {
    }

    /// <summary>A file from a name and a stream, which is read completely here.</summary>
    /// <param name="filename">The name the engine keeps as the name of the resource.</param>
    /// <param name="content">The stream, from its position to its end.</param>
    public FileParameter(string filename, Stream content)
        : this(filename, "application/octet-stream", Take(filename, "application/octet-stream", content), Owned.Yes)
    {
    }

    /// <summary>A file from a name, a content type and a stream, which is read completely here.</summary>
    /// <param name="filename">The name the engine keeps as the name of the resource.</param>
    /// <param name="contentType">The media type, with parameters if it has some (<c>text/plain; charset=UTF-8</c>).</param>
    /// <param name="content">The stream, from its position to its end.</param>
    public FileParameter(string filename, string contentType, Stream content)
        : this(filename, contentType, Take(filename, contentType, content), Owned.Yes)
    {
    }

    /// <summary>A file from a name, a content type and bytes (copied).</summary>
    /// <param name="filename">The name the engine keeps as the name of the resource.</param>
    /// <param name="contentType">The media type, with parameters if it has some.</param>
    /// <param name="content">The bytes.</param>
    public FileParameter(string filename, string contentType, byte[] content)
        : this(filename, contentType, CopyOf(content), Owned.Yes)
    {
    }

    private FileParameter(string filename, string contentType, byte[] content, Owned _)
    {
        ArgumentNullException.ThrowIfNull(content);
        bytes = content;
        name = OperatonFile.RequireName(filename);
        (this.contentType, mediaType) = ParseType(contentType);
    }

    private FileParameter(byte[] content, string answeredName, MediaTypeHeaderValue? answeredType)
    {
        bytes = content;
        name = answeredName;
        mediaType = answeredType ?? new MediaTypeHeaderValue("application/octet-stream");
        contentType = mediaType.ToString();
    }

    /// <summary>The file name; a name the engine would change or refuse is refused.</summary>
    public string Name
    {
        get => name;
        set => name = OperatonFile.RequireName(value);
    }

    /// <summary>The media type, with its parameters; one that cannot be sent is refused.</summary>
    public string ContentType
    {
        get => contentType;
        set => (contentType, mediaType) = ParseType(value);
    }

    /// <summary>A new, read-only stream over the bytes of the file, at its start, every time.</summary>
    public Stream Content => Open();

    /// <summary>Implicit conversion of a file stream to a file, for compatibility.</summary>
    /// <param name="s">A stream of a file on disk.</param>
    /// <returns>The file.</returns>
    public static implicit operator FileParameter(Stream s) => new(s);

    internal MediaTypeHeaderValue MediaType => mediaType;

    internal Stream Open() => new MemoryStream(bytes, writable: false);

    /// <summary>The bytes of a downloaded file: its name as the engine gave it (empty when it gave none or an unusable one) and its type.</summary>
    internal static FileParameter OfAnswer(byte[] content, string name, MediaTypeHeaderValue? type) => new(content, name, type);

    private static (string Text, MediaTypeHeaderValue Parsed) ParseType(string? type)
    {
        ArgumentNullException.ThrowIfNull(type);
        try
        {
            var parsed = MediaTypeHeaderValue.Parse(type);
            return (parsed.ToString(), parsed);
        }
        catch (FormatException e)
        {
            throw new ArgumentException("the content type '" + type + "' is not a media type that can be sent (type/subtype, then parameters such as charset=UTF-8): " + e.Message, nameof(type), e);
        }
    }

    private static string NameOf(Stream content)
    {
        ArgumentNullException.ThrowIfNull(content);
        return content is FileStream fs
            ? Path.GetFileName(fs.Name)
            : throw new ArgumentException("a stream without a file name cannot be uploaded: the engine keeps the name as the name of the resource. Use new FileParameter(name, stream), or OperatonFile.FromBytes, FromText or FromPath.", nameof(content));
    }

    /// <summary>The bytes from a stream, read asynchronously: for <see cref="OperatonFile.FromStreamAsync"/>.</summary>
    internal static async Task<FileParameter> CreateAsync(string filename, string contentType, Stream content, CancellationToken cancellationToken)
    {
        Check(filename, contentType, content);
        Claim(content);
        try
        {
            byte[] read;
            if (content.CanSeek)
            {
                read = new byte[Remaining(content)];
                var count = 0;
                while (count < read.Length)
                {
                    var n = await content.ReadAsync(read.AsMemory(count), cancellationToken).ConfigureAwait(false);
                    if (n == 0)
                    {
                        break;
                    }

                    count += n;
                }

                Array.Resize(ref read, count);
            }
            else
            {
                using var copy = new MemoryStream();
                await content.CopyToAsync(copy, cancellationToken).ConfigureAwait(false);
                read = copy.ToArray();
            }

            return new FileParameter(filename, contentType, read, Owned.Yes);
        }
        catch
        {
            // the stream was not (completely) read: it is not taken by a file, and a second attempt says what went wrong the first time
            Release(content);
            throw;
        }
    }

    private static byte[] CopyOf(byte[] content)
    {
        ArgumentNullException.ThrowIfNull(content);
        return (byte[])content.Clone();
    }

    private static byte[] Take(string filename, string contentType, Stream content)
    {
        Check(filename, contentType, content);
        Claim(content);
        try
        {
            if (content.CanSeek)
            {
                var read = new byte[Remaining(content)];
                var count = 0;
                while (count < read.Length)
                {
                    var n = content.Read(read, count, read.Length - count);
                    if (n == 0)
                    {
                        break;
                    }

                    count += n;
                }

                Array.Resize(ref read, count);
                return read;
            }

            using var copy = new MemoryStream();
            content.CopyTo(copy);
            return copy.ToArray();
        }
        catch
        {
            Release(content);
            throw;
        }
    }

    // the name and the type are checked first: a file that is refused leaves the stream as it was
    private static void Check(string filename, string contentType, Stream content)
    {
        _ = OperatonFile.RequireName(filename);
        _ = ParseType(contentType);
        ArgumentNullException.ThrowIfNull(content);
        if (!content.CanRead)
        {
            throw new ArgumentException("the stream cannot be read", nameof(content));
        }

        // only a stream that can seek can be told to be at its end: a drained stream that cannot is an empty file (use OperatonFile.FromBytes
        // for an empty file on purpose; the library cannot tell the two apart)
        if (content.CanSeek && content.Length > 0 && content.Position >= content.Length)
        {
            throw new ArgumentException("the stream is at its end: it was read already, by another file or by you (a file reads its stream completely when it is created)", nameof(content));
        }
    }

    private static int Remaining(Stream content)
    {
        var remaining = content.Length - content.Position;
        return remaining > Array.MaxLength
            ? throw new ArgumentException("the stream has " + remaining + " bytes, more than a file in memory can hold (about 2 GB)", nameof(content))
            : (int)Math.Max(0, remaining);
    }

    private static void Claim(Stream content)
    {
        lock (Taken)
        {
            if (!Taken.TryAdd(content, new object()))
            {
                throw new ArgumentException("the stream belongs to another FileParameter already: a stream is read once, create the second file from the bytes (OperatonFile.FromBytes) instead", nameof(content));
            }
        }
    }

    private static void Release(Stream content)
    {
        lock (Taken)
        {
            Taken.Remove(content);
        }
    }

    /// <summary>A file the library already holds the only copy of (read from a path): no second copy is made.</summary>
    internal static FileParameter Own(string filename, string contentType, byte[] content) => new(filename, contentType, content, Owned.Yes);
}
