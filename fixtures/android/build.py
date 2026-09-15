#!/usr/bin/env python3
"""Build the offline fixture with an installed Android SDK and JDK 17.

Uses Python's standard library. Does not download dependencies or install an APK.
SPDX-License-Identifier: MIT
"""
from __future__ import annotations

import argparse
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile


def version_key(path: Path) -> tuple[int, ...]:
    return tuple(int(part) for part in re.findall(r"\d+", path.name))


def installed_directory(parent: Path, choice: str | None) -> Path:
    if choice:
        if Path(choice).name != choice:
            raise ValueError("SDK version arguments must be directory names, not paths")
        selected = parent / choice
    else:
        candidates = [p for p in parent.iterdir() if p.is_dir() and re.search(r"\d", p.name)]
        if not candidates:
            raise ValueError(f"No installed SDK components under {parent}")
        selected = max(candidates, key=version_key)
    if not selected.is_dir():
        raise ValueError(f"SDK component is missing: {selected}")
    return selected


def java_tool(name: str, java_home: Path | None) -> Path:
    executable = name + (".exe" if os.name == "nt" else "")
    found = java_home / "bin" / executable if java_home else None
    if found is None:
        on_path = shutil.which(executable)
        found = Path(on_path) if on_path else None
    if found is None or not found.is_file():
        raise ValueError(f"Missing {name}; set JAVA_HOME or --java-home to a JDK 17 installation")
    return found


def run(*args: object) -> None:
    subprocess.run([str(arg) for arg in args], check=True)


def build(args: argparse.Namespace) -> Path:
    source = Path(__file__).resolve().parent
    sdk_value = args.sdk or os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if not sdk_value:
        raise ValueError("Set ANDROID_HOME or pass --sdk with your installed Android SDK path")
    sdk = Path(sdk_value).expanduser().resolve()
    platform = installed_directory(sdk / "platforms", args.platform)
    if not version_key(platform) or version_key(platform)[0] < 36:
        raise ValueError("The fixture requires Android SDK platform 36 or later to compile")
    build_tools = installed_directory(sdk / "build-tools", args.build_tools)
    java_value = args.java_home or os.environ.get("JAVA_HOME")
    java_home = Path(java_value).expanduser().resolve() if java_value else None
    java, javac, keytool = [java_tool(name, java_home) for name in ("java", "javac", "keytool")]
    extension = ".exe" if os.name == "nt" else ""
    aapt2, zipalign = [build_tools / (name + extension) for name in ("aapt2", "zipalign")]
    android_jar = platform / "android.jar"
    d8 = build_tools / "lib" / "d8.jar"
    signer = build_tools / "lib" / "apksigner.jar"
    for required in (aapt2, zipalign, android_jar, d8, signer):
        if not required.is_file():
            raise ValueError(f"Missing SDK tool: {required}")

    output = Path(args.output_dir).expanduser().resolve() if args.output_dir else source / ".build"
    output.mkdir(parents=True, exist_ok=True)
    keystore = output / "debug.keystore"
    if not keystore.exists():
        run(keytool, "-genkeypair", "-noprompt", "-keystore", keystore,
            "-storepass", "android", "-keypass", "android", "-alias", "androiddebugkey",
            "-keyalg", "RSA", "-keysize", "2048", "-validity", "3650",
            "-dname", "CN=Phone Use Synthetic Fixture")

    # Fresh temporary directories prevent stale class files from entering the APK.
    with tempfile.TemporaryDirectory(prefix="compile-", dir=output) as temporary:
        work = Path(temporary)
        classes, dex = work / "classes", work / "dex"
        classes.mkdir()
        dex.mkdir()
        sources = sorted((source / "src").rglob("*.java"))
        if not sources:
            raise ValueError("No fixture Java sources found")
        run(javac, "-encoding", "UTF-8", "-source", "17", "-target", "17",
            "-classpath", android_jar, "-d", classes, *sources)
        run(java, "-cp", d8, "com.android.tools.r8.D8", "--lib", android_jar,
            "--min-api", "30", "--output", dex, *sorted(classes.rglob("*.class")))
        unsigned, aligned = work / "unsigned.apk", work / "aligned.apk"
        run(aapt2, "link", "--manifest", source / "AndroidManifest.xml",
            "-I", android_jar, "-o", unsigned)
        with zipfile.ZipFile(unsigned, "a") as package:
            for dex_file in sorted(dex.glob("*.dex")):
                package.write(dex_file, dex_file.name)
        run(zipalign, "-f", "4", unsigned, aligned)
        apk = output / "phone-use-fixture.apk"
        run(java, "-jar", signer, "sign", "--ks", keystore,
            "--ks-key-alias", "androiddebugkey", "--ks-pass", "pass:android",
            "--key-pass", "pass:android", "--out", apk, aligned)
        run(java, "-jar", signer, "verify", apk)
    return apk


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--sdk", help="Installed Android SDK; otherwise ANDROID_HOME or ANDROID_SDK_ROOT")
    parser.add_argument("--java-home", help="JDK directory; otherwise JAVA_HOME or PATH")
    parser.add_argument("--platform", help="Installed SDK platform directory, e.g. android-36; default: highest installed")
    parser.add_argument("--build-tools", help="Installed build-tools version, e.g. 36.0.0; default: highest installed")
    parser.add_argument("--output-dir", help="Build output and local debug key; default: fixtures/android/.build")
    args = parser.parse_args()
    try:
        apk = build(args)
        digest = hashlib.sha256(apk.read_bytes()).hexdigest()
    except (OSError, ValueError, subprocess.CalledProcessError) as error:
        print(f"Build failed: {error}", file=sys.stderr)
        return 1
    print(f"APK: {apk}\nSHA256: {digest}\nNo device was contacted or modified.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
