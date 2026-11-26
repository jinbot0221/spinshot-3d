"""Exercise a disposable HTTPS server and PostgreSQL database across an API restart."""
import hashlib
import http.cookiejar
import http.client
import io
import json
import os
import ssl
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
from pathlib import Path
from zipfile import ZipFile

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[1]
PASSWORD = "smoke-account-only"
URL = "https://localhost:55443"


def client(cert):
    return urllib.request.build_opener(urllib.request.HTTPSHandler(context=ssl.create_default_context(cafile=cert)),
                                     urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))


def request(opener, path, method="GET", body=None, expected=200, raw=False):
    content_type = "application/octet-stream" if isinstance(body, bytes) else "application/json"
    data = body if isinstance(body, bytes) or body is None else json.dumps(body).encode()
    try:
        with opener.open(urllib.request.Request(URL + path, data, {"Content-Type": content_type}, method=method), timeout=15) as response:
            assert response.status == expected, (path, response.status, expected)
            content = response.read()
            return content if raw else json.loads(content) if content else None
    except urllib.error.HTTPError as error:
        assert error.code == expected, (path, error.code, error.read())
        return None


def main():
    dotnet = os.environ.get("SPINSHOT_TEST_DOTNET", "dotnet")
    assembly = ROOT / "server/bin/Debug/net10.0/Spinshot.dll"
    with tempfile.TemporaryDirectory(prefix="spinshot-api-") as temp:
        directory = Path(temp)
        cert = directory / "cert.pem"
        key = directory / "key.pem"
        subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "1",
            "-subj", "/CN=localhost", "-addext", "subjectAltName=DNS:localhost", "-keyout", key, "-out", cert],
            check=True, capture_output=True)
        password_hash = subprocess.check_output([dotnet, assembly, "hash-password"], input=PASSWORD + "\n", text=True).strip()
        gate = directory / "allow-worker"
        wrapper = directory / "worker.py"
        wrapper.write_text(
            "import runpy, sys, time\n"
            "from pathlib import Path\n"
            f"while not Path({str(gate)!r}).exists(): time.sleep(0.1)\n"
            f"runpy.run_path({str(ROOT / 'worker/process.py')!r}, run_name='__main__')\n"
        )
        environment = dict(os.environ, **{
            "ASPNETCORE_URLS": URL,
            "ASPNETCORE_Kestrel__Certificates__Default__Path": str(cert),
            "ASPNETCORE_Kestrel__Certificates__Default__KeyPath": str(key),
            "ConnectionStrings__Spinshot": os.environ["SPINSHOT_TEST_CONNECTION"],
            "DataRoot": str(directory / "data"),
            "Worker__Python": sys.executable,
            "Worker__Script": str(wrapper),
            "Staff__employee__Hash": password_hash,
            "Staff__other__Hash": password_hash,
            "Staff__manager__Hash": password_hash,
            "Staff__manager__Admin": "true",
        })
        employee, other, manager, guest = (client(cert) for _ in range(4))
        log = directory / "server.log"

        def start():
            with log.open("ab") as stream:
                return subprocess.Popen([dotnet, assembly], cwd=ROOT / "server", env=environment, stdout=stream, stderr=stream)

        def ready(server):
            for _ in range(100):
                if server.poll() is not None:
                    raise RuntimeError("Server terminated during startup")
                try:
                    request(guest, "/health", raw=True)
                    return
                except (urllib.error.URLError, ConnectionError):
                    time.sleep(.15)
            raise RuntimeError("Server failed to become ready")

        def login(opener, name):
            return request(opener, "/api/login", "POST", {"username": name, "password": PASSWORD})

        server = start()
        try:
            ready(server)
            request(guest, "/api/projects", expected=401)
            assert not login(employee, "employee")["admin"]
            login(other, "other")
            assert login(manager, "manager")["admin"]
            data = {"name": "상품", "barcode": "8801", "mode": "quick"}
            first = request(employee, "/api/projects", "POST", data)
            second = request(employee, "/api/projects", "POST", data)
            assert first["managementNumber"] != second["managementNumber"]
            project = "/api/projects/" + first["id"]
            request(other, project + "/jobs", expected=404)
            update = {"name": "검수 상품", "barcode": "8801"}
            request(employee, project, "PUT", update, expected=403)
            changed = request(manager, project, "PUT", update)
            assert changed["name"] == update["name"] and changed["managementNumber"] == first["managementNumber"]
            assert any(item["id"] == first["id"] for item in request(manager, "/api/projects"))
            photo = "ec54546f-283c-4e71-abbd-d1f68741b633"
            upload = project + "/photos/" + photo
            image = Image.new("RGB", (160, 128), (218, 218, 218))
            draw = ImageDraw.Draw(image)
            draw.rectangle((30, 30, 120, 90), fill=(40, 70, 120))
            draw.rectangle((50, 50, 56, 56), fill=(219, 25, 12))
            buffer = io.BytesIO()
            image.save(buffer, "PNG")
            original = buffer.getvalue()
            metadata = {"slot": 0, "size": len(original), "originalName": "original.png"}
            assert request(employee, upload, "PUT", metadata)["offset"] == 0
            assert request(employee, upload + "?offset=0", "PATCH", original[:100])["offset"] == 100
            request(employee, upload + "?offset=0", "PATCH", b"wrong", expected=409)
            cookie = next(iter(next(handler.cookiejar for handler in employee.handlers
                                    if isinstance(handler, urllib.request.HTTPCookieProcessor))))
            disconnected = http.client.HTTPSConnection("localhost", 55443, context=ssl.create_default_context(cafile=cert))
            disconnected.putrequest("PATCH", upload + "?offset=100")
            disconnected.putheader("Content-Length", str(len(original) - 100))
            disconnected.putheader("Cookie", f"{cookie.name}={cookie.value}")
            disconnected.endheaders(original[100:110])
            disconnected.close()
            server.terminate()
            server.wait(15)
            server = start()
            ready(server)
            assert request(employee, upload, "PUT", metadata)["offset"] == 100
            assert request(employee, upload + "?offset=100", "PATCH", original[100:])["complete"]
            downloaded = request(employee, upload + "/original", raw=True)
            assert hashlib.sha256(downloaded).digest() == hashlib.sha256(original).digest()
            request(employee, upload + "/price-tag", "PUT", [49, 49, 9, 9], expected=204)
            request(employee, project + "/defects", "POST", {"photoId": photo, "x": .3, "y": .4, "note": "긁힘"})
            assert request(manager, project + "/defects")[0]["note"] == "긁힘"
            for version in (1, 2):
                job = request(employee, project + "/jobs", "POST", {"photoIds": [photo]})
                assert job["version"] == version
                if version == 1:
                    for _ in range(100):
                        current = next(item for item in request(employee, project + "/jobs") if item["id"] == job["id"])
                        if current["status"] == "running":
                            break
                        time.sleep(.15)
                    else:
                        raise AssertionError("Job did not enter running state")
                    server.terminate()
                    server.wait(15)
                    gate.touch()
                    server = start()
                    ready(server)
                for _ in range(100):
                    state = next(item for item in request(employee, project + "/jobs") if item["id"] == job["id"])
                    if state["status"] == "done":
                        break
                    assert state["status"] != "failed", state
                    time.sleep(.15)
                else:
                    raise AssertionError("Generation did not finish")
                job_path = project + "/jobs/" + job["id"]
                assert request(employee, job_path + "/sources") == [{"file": "000.jpg", "photoId": photo}]
                files = job_path + "/files"
                assert {"000.jpg", "000.png", "000.webp", "viewer.html", "product.zip"} == set(request(employee, files))
                with ZipFile(io.BytesIO(request(employee, files + "/product.zip?download=true", raw=True))) as archive:
                    assert archive.testzip() is None
                    with Image.open(io.BytesIO(archive.read("000.png"))) as result:
                        assert result.getpixel((0, 0))[3] == 0
                        assert result.getpixel((53, 53))[:3] != (219, 25, 12)
                request(other, files + "/000.jpg", expected=404)
            server.terminate()
            server.wait(15)
            server = start()
            ready(server)
            assert sorted(job["version"] for job in request(employee, project + "/jobs")) == [1, 2]
            assert "product.zip" in request(employee, files)
            print("PASS HTTPS/auth isolation, separate barcodes, mid-request disconnect, resumed upload and running job after API restart, immutable original, defects, 2 versions, ZIP/PNG")
        except Exception:
            print(log.read_text(errors="replace"), file=sys.stderr)
            raise
        finally:
            server.terminate()
            server.wait(15)


if __name__ == "__main__":
    main()
