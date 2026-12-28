# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
"""The TLS settings of the configuration, against a local HTTPS server with a throwaway certificate
(made with `openssl` for the test run): each setting changes what the connection does."""

from __future__ import annotations

import http.server
import ssl
import subprocess
import threading
from collections.abc import Iterator
from pathlib import Path

import pytest
import urllib3

import operaton_rest_client as sdk
from operaton_rest_client.generated import VersionApi


@pytest.fixture(scope="module")
def certificate(tmp_path_factory: pytest.TempPathFactory) -> Path:
    """A self-signed certificate for `localhost` (no address in it), also the client certificate."""
    folder = tmp_path_factory.mktemp("tls")
    subprocess.run(
        [
            "openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "2",
            "-keyout", str(folder / "key.pem"), "-out", str(folder / "cert.pem"),
            "-subj", "/CN=localhost", "-addext", "subjectAltName=DNS:localhost",
        ],
        check=True,
        capture_output=True,
    )  # fmt: skip
    return folder


class _Handler(http.server.BaseHTTPRequestHandler):
    def do_GET(self) -> None:
        body = b'{"version": "tls"}'
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *args: object) -> None:
        pass


def _serve(folder: Path, *, client_certificate: bool) -> tuple[http.server.HTTPServer, str]:
    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), _Handler)
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(folder / "cert.pem", folder / "key.pem")
    if client_certificate:
        context.verify_mode = ssl.CERT_REQUIRED
        context.load_verify_locations(folder / "cert.pem")
    server.socket = context.wrap_socket(server.socket, server_side=True)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server, f"https://127.0.0.1:{server.server_address[1]}/engine-rest"


@pytest.fixture
def https(certificate: Path) -> Iterator[str]:
    server, url = _serve(certificate, client_certificate=False)
    yield url
    server.shutdown()


@pytest.fixture
def mutual(certificate: Path) -> Iterator[str]:
    server, url = _serve(certificate, client_certificate=True)
    yield url
    server.shutdown()


def _client(url: str, **settings: object) -> sdk.ApiClient:
    config = sdk.configuration(url, timeout=5)
    for name, value in settings.items():
        assert hasattr(config, name), name
        setattr(config, name, value)  # the TLS settings are set before ApiClient(...) is made
    return sdk.ApiClient(config)


def _version(url: str, **settings: object) -> str | None:
    return VersionApi(_client(url, **settings)).get_rest_api_version().version


def test_a_certificate_that_nobody_trusts_is_refused_by_default(https: str) -> None:
    with pytest.raises(urllib3.exceptions.SSLError):
        _version(https)


@pytest.mark.filterwarnings("ignore::urllib3.exceptions.InsecureRequestWarning")
def test_verify_ssl_false_accepts_it(https: str) -> None:
    assert _version(https, verify_ssl=False) == "tls"


def test_ssl_ca_cert_trusts_it_but_the_name_must_match(https: str, certificate: Path) -> None:
    # the certificate is for `localhost`, the server is reached as 127.0.0.1
    with pytest.raises(urllib3.exceptions.SSLError):
        _version(https, ssl_ca_cert=str(certificate / "cert.pem"))


def test_ca_cert_data_as_pem_text_and_as_der_bytes_trusts_it(https: str, certificate: Path) -> None:
    pem = (certificate / "cert.pem").read_text()
    for data in (pem, ssl.PEM_cert_to_DER_cert(pem)):  # text is PEM, bytes are DER
        assert _version(https, ca_cert_data=data, tls_server_name="localhost") == "tls"


def test_tls_server_name_is_the_name_the_certificate_is_checked_against(
    https: str, certificate: Path
) -> None:
    ca = str(certificate / "cert.pem")
    assert _version(https, ssl_ca_cert=ca, tls_server_name="localhost") == "tls"
    with pytest.raises(urllib3.exceptions.SSLError):
        _version(https, ssl_ca_cert=ca, tls_server_name="other.example")


def test_assert_hostname_false_turns_the_name_check_off(https: str, certificate: Path) -> None:
    ca = str(certificate / "cert.pem")
    assert _version(https, ssl_ca_cert=ca, assert_hostname=False) == "tls"


@pytest.mark.filterwarnings("ignore::urllib3.exceptions.InsecureRequestWarning")
def test_a_client_certificate_is_sent_when_cert_file_and_key_file_are_set(
    mutual: str, certificate: Path
) -> None:
    trust = {"verify_ssl": False}
    with pytest.raises((urllib3.exceptions.SSLError, urllib3.exceptions.ProtocolError)):
        _version(mutual, **trust)
    assert (
        _version(
            mutual,
            cert_file=str(certificate / "cert.pem"),
            key_file=str(certificate / "key.pem"),
            **trust,
        )
        == "tls"
    )


def test_proxy_ssl_context_is_the_context_for_the_handshake_with_the_proxy() -> None:
    context = ssl.create_default_context()
    client = _client(
        "http://engine.example/engine-rest",
        proxy="https://proxy.example:3128",
        proxy_ssl_context=context,
    )
    assert client.rest_client.pool_manager.proxy_config.ssl_context is context  # type: ignore[attr-defined]
