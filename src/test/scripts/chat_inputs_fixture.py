"""Loopback object service for the opt-in chat integration test. Never uses cloud credentials."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import os
import ssl
import subprocess
import threading


class Objects(BaseHTTPRequestHandler):
    data = {}

    def reply(self, content=b""):
        self.send_response(200)
        self.send_header("Content-Length", str(len(content)))
        self.send_header("ETag", '"fixture"')
        self.end_headers()
        self.wfile.write(content)

    def do_PUT(self):
        assert "OSS4-HMAC-SHA256" in self.headers["Authorization"]
        self.data[self.path] = self.rfile.read(int(self.headers["Content-Length"]))
        self.reply()

    def do_GET(self):
        self.reply(self.data[self.path])

    def log_message(self, *_):
        pass


def serve(root, stack):
    key, cert = root / "local.key", root / "local.crt"
    subprocess.run(["openssl", "req", "-newkey", "rsa:2048", "-nodes", "-x509", "-days", "1",
                    "-subj", "/CN=127.0.0.1", "-addext", "subjectAltName=IP:127.0.0.1",
                    "-keyout", key, "-out", cert], check=True, stderr=subprocess.DEVNULL)
    subprocess.run(["keytool", "-importcert", "-file", cert, "-keystore", root / "local.p12",
                    "-storepass", "fixture", "-noprompt"], check=True)
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.load_cert_chain(cert, key)
    server = stack.enter_context(ThreadingHTTPServer(("127.0.0.1", 0), Objects))
    server.socket = tls.wrap_socket(server.socket, server_side=True)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    stack.callback(server.shutdown)
    os.environ["CHAT_FIXTURE_URL"] = f"https://127.0.0.1:{server.server_port}"


def settings(root, upstream):
    return {
        "JAVA_TOOL_OPTIONS": f"-Djavax.net.ssl.trustStore={root / 'local.p12'} -Djavax.net.ssl.trustStorePassword=fixture",
        "CHAT_REQUESTSPERMINUTE": "100",
        "CHAT_CATALOG_ALLOWPROVIDERSWITCH": "true",
        "CHAT_CATALOG_STORAGE_BUCKET": "chat-fixture",
        "CHAT_CATALOG_STORAGE_ENDPOINT": os.environ["CHAT_FIXTURE_URL"],
        "CHAT_CATALOG_STORAGE_DOMAIN": "https://files.example.test",
        "CHAT_CATALOG_STORAGE_REGION": "cn-hangzhou",
        "CHAT_CATALOG_STORAGE_PREFIX": "fixture",
        "CHAT_CATALOG_STORAGE_ACCESSKEYID": "fixture",
        "CHAT_CATALOG_STORAGE_ACCESSKEYSECRET": "fixture",
        "CHAT_CATALOG_TARGETS_VISION_PROVIDER": "second",
        "CHAT_CATALOG_TARGETS_VISION_MODEL": "test-vision",
        "CHAT_CATALOG_TARGETS_VISION_URL": upstream + "/v1/chat/completions",
        "CHAT_CATALOG_TARGETS_VISION_EFFORTS": "low,high",
        "CHAT_CATALOG_TARGETS_VISION_COMPLETIONTOKENS": "true",
        "CHAT_CATALOG_TARGETS_VISION_IMAGES": "true",
        "CHAT_CATALOG_TARGETS_VISION_IMAGEBUDGET": "1024",
        "CHAT_CATALOG_TARGETS_VISION_TEXTFILES": "true",
    }
