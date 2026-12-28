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


using System.IO.Compression;
using Kthoms.Operaton.RestClient.Api;
using Kthoms.Operaton.RestClient.Client;

namespace Kthoms.Operaton.RestClient.Tests;

public class FileStreamTests
{
    /// <summary>A stream that allows only asynchronous reads, as the request body of ASP.NET Core does.</summary>
    private sealed class AsyncOnlyStream : Stream
    {
        private readonly MemoryStream inner;
        private readonly Func<CancellationToken, Task>? beforeRead;

        public AsyncOnlyStream(byte[] bytes, Func<CancellationToken, Task>? beforeRead = null)
        {
            inner = new MemoryStream(bytes);
            this.beforeRead = beforeRead;
        }

        public override bool CanRead => true;

        public override bool CanSeek => false;

        public override bool CanWrite => false;

        public override long Length => throw new NotSupportedException();

        public override long Position { get => throw new NotSupportedException(); set => throw new NotSupportedException(); }

        public override void Flush()
        {
        }

        public override int Read(byte[] buffer, int offset, int count) => throw new InvalidOperationException("Synchronous operations are disallowed");

        public override async ValueTask<int> ReadAsync(Memory<byte> buffer, CancellationToken cancellationToken = default)
        {
            if (beforeRead is not null)
            {
                await beforeRead(cancellationToken);
            }

            return await inner.ReadAsync(buffer, cancellationToken);
        }

        public override long Seek(long offset, SeekOrigin origin) => throw new NotSupportedException();

        public override void SetLength(long value) => throw new NotSupportedException();

        public override void Write(byte[] buffer, int offset, int count) => throw new NotSupportedException();
    }

    /// <summary>Fails once, then reads.</summary>
    private sealed class FlakyStream : MemoryStream
    {
        private bool failed;

        public FlakyStream(byte[] bytes) : base(bytes)
        {
        }

        public override int Read(byte[] buffer, int offset, int count)
        {
            if (!failed)
            {
                failed = true;
                throw new IOException("disk went away");
            }

            return base.Read(buffer, offset, count);
        }
    }

    [Fact]
    public async Task AStreamThatAllowsOnlyAsynchronousReadsIsUploadedThroughFromStreamAsync()
    {
        var bytes = "<definitions/>"u8.ToArray();
        Assert.Throws<InvalidOperationException>(() => new FileParameter("a.bpmn", new AsyncOnlyStream(bytes)));
        var file = await OperatonFile.FromStreamAsync("a.bpmn", new AsyncOnlyStream(bytes), "text/xml");
        Assert.Equal(bytes, file.Content.ReadAllBytes());
        Assert.Equal("text/xml", file.ContentType);

        using var stub = new StubServer();
        using var client = Helpers.Client(stub);
        await client.Api<IDeploymentApi>().CreateDeploymentAsync(data: file);
        Assert.Equal(bytes, Helpers.Parts(stub.Requests.Single()).Single(p => p.FileName == "a.bpmn").Content);
    }

    [Fact]
    public async Task TheAsynchronousReadIsCancelledByTheTokenAndTheStreamIsThenFreeForANewFile()
    {
        using var cancel = new CancellationTokenSource(TimeSpan.FromMilliseconds(200));
        var stream = new AsyncOnlyStream(new byte[] { 1, 2, 3 }, token => Task.Delay(Timeout.Infinite, token));
        await Assert.ThrowsAnyAsync<OperationCanceledException>(() => OperatonFile.FromStreamAsync("a.bin", stream, cancellationToken: cancel.Token));

        // the read did not finish: the stream was not taken by a file, so the second attempt does not say "belongs to another FileParameter"
        var again = await OperatonFile.FromStreamAsync("a.bin", new AsyncOnlyStream(new byte[] { 1 }));
        Assert.Single(again.Content.ReadAllBytes());
    }

    [Fact]
    public async Task ARefusedFileLeavesTheStreamAndAReadErrorFreesIt()
    {
        var stream = new FlakyStream(new byte[] { 1, 2, 3 });
        Assert.Throws<IOException>(() => new FileParameter("a.bin", stream));
        stream.Position = 0;
        var file = new FileParameter("a.bin", stream); // the stream is not marked as taken by the file that failed
        Assert.Equal(new byte[] { 1, 2, 3 }, file.Content.ReadAllBytes());
        stream.Position = 0;
        var second = Assert.Throws<ArgumentException>(() => new FileParameter("b.bin", stream));
        Assert.Contains("another FileParameter", second.Message, StringComparison.Ordinal);
        await Assert.ThrowsAsync<ArgumentException>(() => OperatonFile.FromStreamAsync("c.bin", stream));
    }

    [Fact]
    public void AStreamThatWasReadToItsEndIsRefusedWhenItCanSeekAndIsAnEmptyFileWhenItCannotTell()
    {
        var seekable = new MemoryStream(new byte[] { 1, 2 });
        seekable.ReadAllBytes();
        Assert.Throws<ArgumentException>(() => new FileParameter("a.bin", seekable));

        // a stream that cannot seek cannot be told to be at its end from one that is empty: the README says so, FromBytes is the way to an empty file on purpose
        using var packed = new MemoryStream();
        using (var gzip = new GZipStream(packed, CompressionLevel.Fastest, leaveOpen: true))
        {
            gzip.Write(new byte[] { 1 });
        }

        packed.Position = 0;
        using var reader = new GZipStream(packed, CompressionMode.Decompress);
        reader.ReadAllBytes();
        Assert.Empty(new FileParameter("a.bin", reader).Content.ReadAllBytes());
    }

    [Fact]
    public void AStreamOfMoreThanTheLargestArrayIsRefusedByItsSizeNotByAnOutOfMemory()
    {
        var huge = new LengthOnlyStream(Array.MaxLength + 1L);
        var e = Assert.Throws<ArgumentException>(() => new FileParameter("big.bin", huge));
        Assert.Contains("2 GB", e.Message, StringComparison.Ordinal);
    }

    private sealed class LengthOnlyStream : Stream
    {
        private readonly long length;

        public LengthOnlyStream(long length) => this.length = length;

        public override bool CanRead => true;

        public override bool CanSeek => true;

        public override bool CanWrite => false;

        public override long Length => length;

        public override long Position { get; set; }

        public override void Flush()
        {
        }

        public override int Read(byte[] buffer, int offset, int count) => throw new InvalidOperationException("must not be read");

        public override long Seek(long offset, SeekOrigin origin) => throw new NotSupportedException();

        public override void SetLength(long value) => throw new NotSupportedException();

        public override void Write(byte[] buffer, int offset, int count) => throw new NotSupportedException();
    }

    [Theory]
    [InlineData("\u00a0a.bpmn")]
    [InlineData("a.bpmn\u00a0")]
    [InlineData("\u3000a.bpmn")]
    [InlineData("a.bpmn\u3000")]
    [InlineData("=?UTF-8?Q?a\u00a0b?=.txt")]
    [InlineData("a b.bpmn")]
    public void OnlyTheAsciiSpaceStartsOrEndsARefusedNameOtherUnicodeSpacesAreKeptByTheEngine(string name) =>
        Assert.Equal(name, OperatonFile.RequireName(name));

    [Theory]
    [InlineData(" a.bpmn")]
    [InlineData("a.bpmn ")]
    [InlineData("   ")]
    public void TheAsciiSpaceAtTheStartOrEndIsRefused(string name) => Assert.Throws<ArgumentException>(() => OperatonFile.RequireName(name));

    [Fact]
    public async Task ADownloadedFileWithoutANameIsRefusedWithTheClearMessageWhenItIsUploaded()
    {
        using var stub = new StubServer(r => r.Method == "GET" ? new Reply(200, new byte[] { 1 }, "application/octet-stream") : new Reply(200));
        using var client = Helpers.Client(stub);
        var downloaded = (await client.Api<IProcessInstanceApi>().GetProcessInstanceVariableBinaryWithHttpInfoAsync("1", "v")).Data!;
        Assert.Equal(string.Empty, downloaded.Name);
        var e = await Assert.ThrowsAsync<ArgumentException>(() => client.Api<IDeploymentApi>().CreateDeploymentAsync(data: downloaded));
        Assert.Contains("needs a name", e.Message, StringComparison.Ordinal);
        Assert.Single(stub.Requests);
    }
}
