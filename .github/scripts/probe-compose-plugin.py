"""Snapshot public POM availability after a failed build, without logging responses."""

import re
import subprocess
import tempfile
import tomllib
import xml.etree.ElementTree as ET
from pathlib import Path

# settings.gradle.kts pluginManagement order for org.jetbrains.kotlin.
# The Google repository's group filter excludes both Compose plugin groups.
REPOSITORIES = (
    ("maven-central", "https://repo.maven.apache.org/maven2"),
    ("gradle-plugin-portal", "https://plugins.gradle.org/m2"),
)
PLUGIN_ID = "org.jetbrains.kotlin.plugin.compose"
IMPLEMENTATION = ("org.jetbrains.kotlin", "compose-compiler-gradle-plugin")
VERSION = re.compile(r"[0-9][A-Za-z0-9._-]{0,63}")
MAX_POM_BYTES = 128 * 1024
CURL_ERRORS = {
    5: "proxy_dns",
    6: "dns",
    7: "connection",
    18: "incomplete_response",
    28: "timeout",
    35: "tls",
    47: "redirect_limit",
    51: "tls_certificate",
    52: "empty_response",
    56: "receive",
    60: "tls_certificate",
    63: "response_too_large",
    77: "tls_ca_file",
}


def pom_path(group, artifact, version):
    return f"{group.replace('.', '/')}/{artifact}/{version}/{artifact}-{version}.pom"


def read_pom(body):
    with body.open("rb") as file:
        data = file.read(MAX_POM_BYTES + 1)
    if len(data) > MAX_POM_BYTES or b"\x00" in data or b"<!DOCTYPE" in data:
        raise ValueError("unsupported XML")
    pom = ET.fromstring(data)
    if pom.tag not in ("project", "{http://maven.apache.org/POM/4.0.0}project"):
        raise ValueError("not a Maven POM")
    return pom


def probe(repository, kind, path):
    name, base = repository
    with tempfile.TemporaryDirectory() as directory:
        body = Path(directory) / "pom"
        try:
            result = subprocess.run(
                [
                    "curl", "-q", "--silent", "--globoff",
                    "--proto", "=https", "--proto-redir", "=https",
                    "--location", "--max-redirs", "3",
                    "--connect-timeout", "3", "--max-time", "5",
                    "--max-filesize", str(MAX_POM_BYTES), "--output", str(body),
                    "--write-out", "%{http_code} %{time_total}", "--", f"{base}/{path}",
                ],
                stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                encoding="ascii", errors="replace", timeout=7, check=False,
            )
        except subprocess.TimeoutExpired:
            print(f"{name} {kind} http=unavailable time_s=unavailable error=timeout")
            return None
        except OSError:
            print(f"{name} {kind} http=unavailable time_s=unavailable error=curl_unavailable")
            return None

        metrics = re.fullmatch(r"([0-9]{3}) ([0-9]+\.[0-9]+)", result.stdout)
        status, seconds = metrics.groups() if metrics else ("unavailable", "unavailable")
        error = CURL_ERRORS.get(result.returncode, f"curl_exit_{result.returncode}")
        pom = None
        if result.returncode == 0:
            error = "http_status"
            if status == "200":
                try:
                    pom = read_pom(body)
                    error = "none"
                except (OSError, ValueError, ET.ParseError):
                    error = "invalid_pom"
        print(f"{name} {kind} http={status} time_s={seconds} error={error}")
        return pom


def implementation_version(marker):
    if marker is None:
        return None
    for dependency in marker.findall("./{*}dependencies/{*}dependency"):
        coordinates = (dependency.findtext("{*}groupId"), dependency.findtext("{*}artifactId"))
        version = dependency.findtext("{*}version", "")
        if coordinates == IMPLEMENTATION and VERSION.fullmatch(version):
            return version
    return None


def main():
    try:
        with Path("gradle/libs.versions.toml").open("rb") as file:
            catalog = tomllib.load(file)
        plugin = catalog["plugins"]["compose-compiler"]
        version = catalog["versions"][plugin["version"]["ref"]]
        if plugin["id"] != PLUGIN_ID or not VERSION.fullmatch(version):
            raise ValueError("unexpected Compose plugin entry")
    except (OSError, KeyError, TypeError, ValueError):
        print("compose-plugin error=invalid_version_catalog")
        return

    marker_path = pom_path(PLUGIN_ID, f"{PLUGIN_ID}.gradle.plugin", version)
    targets = [
        implementation_version(probe(repository, "marker", marker_path))
        for repository in REPOSITORIES
    ]
    confirmed_version = next((target for target in targets if target is not None), None)
    for repository, target in zip(REPOSITORIES, targets):
        resolved = target or confirmed_version
        # When neither marker is available, still probe the expected Kotlin
        # implementation coordinate and label it as unconfirmed by this probe.
        kind = "implementation" if resolved else "expected-implementation"
        probe(repository, kind, pom_path(*IMPLEMENTATION, resolved or version))


if __name__ == "__main__":
    try:
        main()
    except OSError:
        print("compose-plugin error=local_io")
