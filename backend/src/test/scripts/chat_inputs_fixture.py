"""Disposable TLS RustFS on loopback, with no external bucket or cloud credentials."""
from datetime import datetime, timezone
import os
import secrets
import socket
import ssl
import subprocess
import time
import urllib.error
import urllib.request
from urllib.parse import parse_qs, urlsplit


def serve(root, stack):
    tls = root / "tls"
    tls.mkdir()
    (root / "objects").mkdir()
    key, cert = tls / "rustfs_key.pem", tls / "rustfs_cert.pem"
    subprocess.run(["openssl", "req", "-newkey", "rsa:2048", "-nodes", "-x509", "-days", "1",
                    "-subj", "/CN=127.0.0.1", "-addext", "subjectAltName=IP:127.0.0.1",
                    "-keyout", key, "-out", cert], check=True, stderr=subprocess.DEVNULL)
    subprocess.run(["keytool", "-importcert", "-file", cert, "-keystore", root / "local.p12",
                    "-storepass", "fixture", "-noprompt"], check=True)
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        address = f"127.0.0.1:{sock.getsockname()[1]}"
    endpoint = "https://" + address
    secret = secrets.token_hex(24)
    env = {"PATH": os.environ["PATH"], "RUSTFS_ACCESS_KEY": "fixture-test", "RUSTFS_SECRET_KEY": secret,
           "RUSTFS_REGION": "us-east-1", "RUSTFS_CONSOLE_ENABLE": "false"}
    if os.name == "nt":
        # Winsock needs SystemRoot when running RustFS with an isolated environment.
        env["SystemRoot"] = os.environ["SystemRoot"]
    image = os.environ.get("CHAT_TEST_RUSTFS_IMAGE")
    if image:
        name = "chat-files-test-" + secrets.token_hex(6)
        command = ["docker", "run", "--rm", "--name", name, "--entrypoint", "/usr/bin/rustfs",
                   "--user", str(os.getuid()), "--tmpfs", "/data:rw,mode=1777,size=256m",
                   "-p", address + ":9000", "-v", f"{tls}:/tls:ro",
                   "-e", "RUSTFS_ACCESS_KEY", "-e", "RUSTFS_SECRET_KEY", "-e", "RUSTFS_REGION",
                   "-e", "RUSTFS_CONSOLE_ENABLE", image, "server", "--address", "0.0.0.0:9000",
                   "--tls-path", "/tls", "/data"]
        env = os.environ | env
    else:
        command = ["rustfs", "server", "--address", address, "--tls-path", tls, root / "objects"]
    server = stack.enter_context(subprocess.Popen(
        command, cwd=root, env=env, stdout=stack.enter_context((root / "rustfs.log").open("wb")), stderr=subprocess.STDOUT))
    if image:
        stack.callback(subprocess.run, ["docker", "stop", "-t", "2", name], stdout=subprocess.DEVNULL)
    else:
        stack.callback(server.terminate)
    for _ in range(100):
        if server.poll() is not None:
            raise RuntimeError("Test RustFS exited before startup")
        try:
            with urllib.request.build_opener(urllib.request.ProxyHandler({}),
                    urllib.request.HTTPSHandler(context=ssl.create_default_context(cafile=cert))).open(
                    endpoint + "/health", timeout=1):
                break
        except OSError:
            time.sleep(.1)
    subprocess.run(["curl", "--noproxy", "*", "-fsS", "--max-time", "10", "--cacert", cert,
                    "--aws-sigv4", "aws:amz:us-east-1:s3", "-u", "fixture-test:" + secret, "-X", "PUT",
                    endpoint + "/chat-fixture"], check=True)
    os.environ.update(CHAT_FIXTURE_URL=endpoint, CHAT_FIXTURE_SECRET=secret, CHAT_FIXTURE_CA=str(cert))


def verify_links(preview, original, download, source, generated=False):
    context = ssl.create_default_context(cafile=os.environ["CHAT_FIXTURE_CA"])
    client = urllib.request.build_opener(urllib.request.ProxyHandler({}), urllib.request.HTTPSHandler(context=context))
    for url in (preview, original, download):
        folder = "generated" if generated else "uploads"
        assert url.startswith(os.environ["CHAT_FIXTURE_URL"] + "/chat-fixture/fixture/" + folder + "/")
        assert "X-Amz-Signature=" in url and "X-Amz-Expires=300" in url
        with client.open(url, timeout=10) as result:
            assert "no-store" in result.headers["Cache-Control"]
            content = result.read()
            if url == preview:
                assert ".preview.png?" in url and content.startswith(bytes.fromhex("89504e470d0a1a0a"))
            elif url == original:
                assert content == source
            else:
                assert content == (source if generated else b"fixture-value")
                assert result.headers["Content-Disposition"].startswith("attachment;")
    try:
        client.open(original.split("?")[0], timeout=5)
    except urllib.error.HTTPError as exc:
        with exc:
            assert exc.code == 403
    else:
        raise AssertionError("Anonymous access to original")


def verify_expiry(links):
    def expiry(link):
        query = parse_qs(urlsplit(link).query)
        date = datetime.strptime(query["X-Amz-Date"][0], "%Y%m%dT%H%M%SZ").replace(tzinfo=timezone.utc)
        return date.timestamp() + int(query["X-Amz-Expires"][0])

    context = ssl.create_default_context(cafile=os.environ["CHAT_FIXTURE_CA"])
    client = urllib.request.build_opener(urllib.request.ProxyHandler({}), urllib.request.HTTPSHandler(context=context))
    print("Checking expiry of links issued before logical deletion.", flush=True)
    time.sleep(max(0, max(map(expiry, links)) + 2 - time.time()))
    for link in links:
        try:
            with client.open(link, timeout=5):
                raise AssertionError("Expired private link still allowed")
        except urllib.error.HTTPError as exc:
            with exc:
                assert exc.code == 403, exc.code
    print("RustFS: preview, original and download denied after actual signature expiry.")


def settings(root, upstream):
    return {
        "JAVA_TOOL_OPTIONS": f"-Djavax.net.ssl.trustStore={root / 'local.p12'} -Djavax.net.ssl.trustStorePassword=fixture",
        "CHAT_REQUESTSPERMINUTE": "100",
        "CHAT_CATALOG_ALLOWPROVIDERSWITCH": "true",
        "CHAT_CATALOG_STORAGE_BUCKET": "chat-fixture",
        "CHAT_CATALOG_STORAGE_ENDPOINT": os.environ["CHAT_FIXTURE_URL"],
        "CHAT_CATALOG_STORAGE_DOMAIN": os.environ["CHAT_FIXTURE_URL"],
        "CHAT_CATALOG_STORAGE_REGION": "us-east-1",
        "CHAT_CATALOG_STORAGE_PREFIX": "fixture",
        "CHAT_CATALOG_STORAGE_ACCESSKEYID": "fixture-test",
        "CHAT_CATALOG_STORAGE_ACCESSKEYSECRET": os.environ["CHAT_FIXTURE_SECRET"],
        "CHAT_CATALOG_TARGETS_STUDIO_PROVIDER": "default",
        "CHAT_CATALOG_TARGETS_STUDIO_MODEL": "test-image",
        "CHAT_CATALOG_TARGETS_STUDIO_OUTPUTTYPE": "image",
        "CHAT_CATALOG_TARGETS_STUDIO_URL": upstream + "/v1/images/generations",
        "CHAT_CATALOG_TARGETS_VISION_PROVIDER": "second",
        "CHAT_CATALOG_TARGETS_VISION_MODEL": "test-vision",
        "CHAT_CATALOG_TARGETS_VISION_URL": upstream + "/v1/chat/completions",
        "CHAT_CATALOG_TARGETS_VISION_EFFORTS": "low,high",
        "CHAT_CATALOG_TARGETS_VISION_COMPLETIONTOKENS": "true",
        "CHAT_CATALOG_TARGETS_VISION_MAXOUTPUTTOKENS": "4096",
        "CHAT_CATALOG_TARGETS_VISION_IMAGES": "true",
        "CHAT_CATALOG_TARGETS_VISION_IMAGEBUDGET": "1024",
        "CHAT_CATALOG_TARGETS_VISION_TEXTFILES": "true",
        "CHAT_CATALOG_TARGETS_VISION_DEEPSEEKFILES": "true",
    }
