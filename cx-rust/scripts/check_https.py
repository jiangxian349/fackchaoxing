"""Run the Rust transport against a local HTTPS server. Requires Python cryptography."""
from datetime import datetime, timezone, timedelta
from http.server import HTTPServer, BaseHTTPRequestHandler
from ipaddress import ip_address
from pathlib import Path
from tempfile import TemporaryDirectory
from threading import Thread
import json
import ssl
import subprocess

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.x509.oid import NameOID, ExtendedKeyUsageOID

from project import CORE, host_env


def certificates(work):
    now = datetime.now(timezone.utc)

    def new(name, ca, issuer=None, signing_key=None):
        key = ec.generate_private_key(ec.SECP256R1())
        subject = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, name)])
        builder = (x509.CertificateBuilder().serial_number(x509.random_serial_number())
                   .not_valid_before(now - timedelta(minutes=2))
                   .not_valid_after(now + timedelta(hours=1))
                   .public_key(key.public_key()).issuer_name(issuer or subject).subject_name(subject)
                   .add_extension(x509.BasicConstraints(ca, None), critical=True))
        if not ca:
            hosts = [x509.IPAddress(ip_address("127.0.0.1"))]
            builder = (builder.add_extension(x509.SubjectAlternativeName(hosts), critical=False)
                       .add_extension(x509.ExtendedKeyUsage([ExtendedKeyUsageOID.SERVER_AUTH]), critical=False))
        return builder.sign(signing_key or key, hashes.SHA256()), key

    root, signing_key = new("Local unit testing only", True)
    cert, key = new("127.0.0.1", False, root.subject, signing_key)
    pem = serialization.Encoding.PEM
    (work / "root.pem").write_bytes(root.public_bytes(pem))
    (work / "local.pem").write_bytes(cert.public_bytes(pem) + key.private_bytes(
        pem, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()))
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.load_cert_chain(work / "local.pem")
    return ctx


class Fixture(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def reply(self, data, code=200):
        raw = data if isinstance(data, bytes) else json.dumps(data).encode("utf8")
        self.send_response(code)
        if code == 302:
            self.send_header("Location", "/unexpected")
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        try:
            self.wfile.write(raw)
        except (ConnectionError, ssl.SSLError):
            if self.path != "/relay/large":
                raise

    def accept(self, anthropic):
        self.server.visited.append((self.command, self.path, anthropic))
        if anthropic:
            return (self.headers.get("x-api-key") == "fixture-only"
                    and self.headers.get("anthropic-version") == "2023-06-01"
                    and self.headers.get("Authorization") is None)
        return (self.headers.get("Authorization") == "Bearer fixture-only"
                and not self.headers.get("x-api-key") and not self.headers.get("anthropic-version"))

    def do_GET(self):
        if self.path != "/relay/v1/models" or not self.accept("x-api-key" in self.headers):
            return self.reply({}, 403)
        self.reply({"data": [{"id": "fixture"}]})

    def do_POST(self):
        path = self.path.removeprefix("/relay/")
        size = int(self.headers.get("Content-Length", -1))
        if not 0 < size <= 65536 or self.headers.get_content_type() != "application/json":
            return self.reply({}, 400)
        raw = self.rfile.read(size)
        if b"fixture-only" in raw or not self.accept(path == "v1/messages"):
            return self.reply({}, 403)
        body = json.loads(raw)
        if body.get("model") != "fixture":
            return self.reply({}, 400)
        text = "17"
        if path.startswith("v1/"):
            if path == "v1/messages":
                data = body["messages"][0]["content"][0]["text"]
            elif path == "v1/responses":
                data = body["input"][0]["content"][0]["text"]
            else:
                data = body["messages"][1]["content"]
            page = json.loads(data)
            if page.get("type") == "fill":
                if page.get("blanks") != 5 or page.get("options") != []:
                    return self.reply({}, 400)
                title = page["title"]
                if title.startswith("格式自检。") and title.count("____") == 5 and title.count("\n") == 2:
                    text = json.dumps({"answers": ["01", "02", "03", "04", "05"]})
                elif title == "Offline program\ndef fixture():\n    return (____, ____, ____, ____, ____)":
                    text = json.dumps({"answers": []})
                else:
                    return self.reply({}, 400)
        if path == "v1/chat/completions" and body["messages"][1]["role"] == "user":
            self.reply({"choices": [{"message": {"content": text}}]})
        elif path == "v1/messages" and body.get("system") and body["messages"][0]["role"] == "user":
            self.reply({"content": [{"type": "text", "text": text}]})
        elif path == "v1/responses" and body.get("instructions") and body["input"][0]["role"] == "user":
            self.reply({"output": [{"type": "message", "content": [{"type": "output_text", "text": text}]}]})
        elif path in {"denied", "slowdown", "jump", "down"}:
            self.reply({}, {"denied": 401, "slowdown": 429, "jump": 302, "down": 503}[path])
        elif path == "invalid":
            self.reply(b"{incomplete")
        elif path == "large":
            self.reply(b" " * (1024 * 1024 + 1))
        else:
            self.reply({}, 400)


def main():
    with TemporaryDirectory(prefix="study-loopback-") as temp, HTTPServer(("127.0.0.1", 0), Fixture) as server:
        work = Path(temp)
        server.visited = []
        server.socket = certificates(work).wrap_socket(server.socket, server_side=True)
        run = Thread(target=server.serve_forever, daemon=True)
        run.start()
        try:
            env = host_env(CX_FIXTURE_CA=str(work / "root.pem"), CX_FIXTURE_PORT=str(server.server_port))
            subprocess.run(["cargo", "test", "--locked", "--lib", "client::loopback::https_requests",
                            "--", "--ignored", "--exact"], cwd=CORE,
                           check=True, env=env)
            if (len(server.visited) != 18 or any(path == "/unexpected" for _, path, _ in server.visited)
                    or [ant for verb, _, ant in server.visited if verb == "GET"] != [False, True, False]):
                raise ValueError("Unexpected request count, authentication or redirect")
            print("PASS 18 loopback TLS requests, 3 API formats, 3 model lookups, 3 five-blank checks, 3 empty arrays, 6 failure paths")
        finally:
            server.shutdown()
            run.join()


if __name__ == "__main__":
    main()
