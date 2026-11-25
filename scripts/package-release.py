"""Assemble the tested server or a domain-specific WeChat project. Python 3.10+."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import stat
import subprocess
import tempfile
from urllib.parse import urlsplit
import zipfile


ROOT = Path(__file__).resolve().parents[1]
ADMIN = ROOT / "frontend/junzhou-admin-vue3"
MINIAPP = ROOT / "weixin-uniapp"
BACKEND = "backend/junzhou-take-out"
DEFAULT_JAR = ROOT / BACKEND / "junzhou-server/target/junzhou-server-1.0-SNAPSHOT.jar"
PREVIEW_ORIGIN = "https://api.example.invalid"


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def require_clean(paths):
    changes = git("status", "--porcelain", "--untracked-files=all", "--", *paths)
    if changes:
        raise ValueError("Commit release inputs first:\n" + os.fsdecode(changes))


def npm_build(project, script, settings):
    npm = shutil.which("npm.cmd" if os.name == "nt" else "npm")
    if not npm:
        raise ValueError("npm is required to build the frontend.")
    subprocess.run([npm, "run", script], cwd=project, check=True,
                   env={**os.environ, **settings})


def assets(directory, extensions, exclude=()):
    result = {}
    for path in sorted(directory.rglob("*")):
        if path.is_symlink():
            raise ValueError(f"Unexpected symlink in build: {path}")
        if path.is_file() and path.name not in exclude:
            if path.suffix.lower() not in extensions or path.name.startswith("."):
                raise ValueError(f"Unexpected build artifact: {path}")
            result[path.relative_to(directory).as_posix()] = path.read_bytes()
    return result


def server(revision, jar_path):
    require_clean([BACKEND, ADMIN.relative_to(ROOT).as_posix(), "deploy", "scripts/package-release.py"])
    candidate = json.loads((ROOT / "deploy/backend-candidate.json").read_bytes())
    subprocess.run(["git", "diff", "--quiet", candidate["source_commit"], revision,
                    "--", BACKEND], cwd=ROOT, check=True)
    jar = jar_path.read_bytes()
    if digest(jar) != candidate["sha256"]:
        raise ValueError("JAR differs from deploy/backend-candidate.json")
    with zipfile.ZipFile(jar_path) as archive:
        names = archive.namelist()
        if "BOOT-INF/classes/com/junzhou/JunzhouApplication.class" not in names:
            raise ValueError("Executable Spring Boot application is missing")
        if any(name.startswith("BOOT-INF/classes/") and
               (name.endswith((".pem", ".key", ".p12", ".jks")) or
                Path(name).name in {"application-dev.yml", "application-prod.yml", ".env"})
               for name in names):
            raise ValueError("Local configuration or key material found inside JAR")

    npm_build(ADMIN, "build", {"VITE_BASE_API": "/api", "VITE_SOCKET_URL": "/ws/",
                               "VITE_DELETE_PERMISSIONS": "false"})
    web = assets(ADMIN / "dist", {".html", ".js", ".css", ".png", ".mp3", ".ico",
                                  ".jpg", ".svg", ".woff", ".woff2", ".webp"})
    if "index.html" not in web or not any(p.endswith(".js") for p in web):
        raise ValueError("Incomplete admin build")
    files = {"admin/" + name: data for name, data in web.items()}
    files["backend/junzhou-server.jar"] = jar
    # Read tracked deployment templates from Git, preserving LF on Windows.
    for raw in git("ls-tree", "-rz", "--name-only", revision, "--", "deploy").split(b"\0"):
        if raw:
            name = raw.decode("utf-8")
            files[name] = git("show", f"{revision}:{name}")
    files["release.json"] = (json.dumps({"source_commit": revision, "backend": candidate},
                                        indent=2) + "\n").encode()
    manifest = "".join(f"{digest(data)}  {name}\n" for name, data in sorted(files.items()))
    files["SHA256SUMS"] = manifest.encode()
    return files


def miniapp(origin, preview):
    require_clean(["weixin-uniapp", "scripts/package-release.py"])
    host = (urlsplit(origin).hostname or "").lower().rstrip(".")
    if not preview and (host.endswith((".invalid", ".test", ".example")) or any(
            host == suffix or host.endswith("." + suffix)
            for suffix in ("example.com", "example.net", "example.org"))):
        raise ValueError("A production miniapp requires the actual API domain")
    npm_build(MINIAPP, "build:mp-weixin", {"VITE_MINIAPP_API_BASE_URL": origin})
    files = assets(MINIAPP / "unpackage/dist/build/mp-weixin",
                   {".json", ".js", ".wxss", ".wxml", ".wxs", ".png", ".jpg", ".gif", ".svg", ".webp"},
                   exclude={"project.private.config.json"})
    if not {"app.json", "project.config.json", "app.js"} <= files.keys():
        raise ValueError("Incomplete WeChat project")
    if not any(origin.rstrip("/").encode() in data for name, data in files.items()
               if name.endswith(".js")):
        raise ValueError("Built miniapp does not contain the requested API origin")
    return files


def publish(output, label, files):
    output.mkdir(parents=True, exist_ok=True)
    destination = output / label
    if destination.exists():
        raise ValueError(f"Release already exists: {destination}")
    with tempfile.TemporaryDirectory(dir=output) as temporary:
        stage = Path(temporary) / label
        stage.mkdir()
        bundle = stage / (label + ".zip")
        with zipfile.ZipFile(bundle, "w") as archive:
            for name, data in sorted(files.items()):
                entry = zipfile.ZipInfo(name)
                entry.create_system = 3
                mode = 0o755 if name.endswith(".sh") else 0o644
                entry.external_attr = (stat.S_IFREG | mode) << 16
                entry.compress_type = zipfile.ZIP_STORED if name.endswith(".jar") else zipfile.ZIP_DEFLATED
                archive.writestr(entry, data)
        with zipfile.ZipFile(bundle) as archive:
            for name, original in files.items():
                if archive.read(name) != original:
                    raise ValueError(f"Archive verification failed: {name}")
        (stage / (bundle.name + ".sha256")).write_bytes(
            f"{digest(bundle.read_bytes())}  {bundle.name}\n".encode())
        stage.rename(destination)
    print(destination / bundle.name)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=ROOT / "release-output")
    actions = parser.add_subparsers(dest="kind", required=True)
    actions.add_parser("server").add_argument("--jar", type=Path, default=DEFAULT_JAR)
    actions.add_parser("miniapp").add_argument("--api-origin", required=True)
    actions.add_parser("miniapp-preview")
    args = parser.parse_args()
    revision = git("rev-parse", "HEAD").decode().strip()
    label = f"junzhou-{args.kind}-{revision[:12]}"
    if args.kind == "server":
        files = server(revision, args.jar)
    else:
        preview = args.kind == "miniapp-preview"
        origin = PREVIEW_ORIGIN if preview else args.api_origin.rstrip("/")
        files = miniapp(origin, preview)
        if not preview:
            label += "-" + digest(origin.encode())[:8]
    if git("rev-parse", "HEAD").decode().strip() != revision:
        raise ValueError("Source revision changed during build")
    publish(args.output, label, files)


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, subprocess.CalledProcessError, zipfile.BadZipFile) as error:
        raise SystemExit(str(error))
