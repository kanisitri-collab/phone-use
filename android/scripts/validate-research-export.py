#!/usr/bin/env python3
"""Validate a fresh Android research export without network, Gradle, or a device."""

import hashlib
import json
from pathlib import Path
import re
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]
ANDROID = "{http://schemas.android.com/apk/res/android}"


def digest(data):
    return hashlib.sha256(data).hexdigest()


def check(condition, message):
    if not condition:
        raise SystemExit("FAIL: " + message)


def main():
    inventory = json.loads((ROOT / "SOURCE-INVENTORY.json").read_text(encoding="utf-8"))
    for entry in inventory["sourceFiles"]:
        relative = Path(entry["path"])
        check(not relative.is_absolute() and ".." not in relative.parts, "invalid inventory path")
        file = ROOT / relative
        check(file.is_file() and not file.is_symlink(), "missing source: " + entry["path"])
        data = file.read_bytes()
        if entry["encoding"] == "utf-8-lf":
            data = data.replace(b"\r\n", b"\n")
        expected = inventory.get("exportOverrides", {}).get(entry["path"], {}).get(
            "canonicalSha256", entry["canonicalSha256"]
        )
        check(digest(data) == expected, "source hash mismatch: " + entry["path"])

    known = {entry["path"] for entry in inventory["sourceFiles"]} | set(inventory["publicationSupportFiles"])
    actual = {p.relative_to(ROOT).as_posix() for p in ROOT.rglob("*") if p.is_file()}
    check(actual <= known, "unexpected export files: " + ", ".join(sorted(actual - known)))
    for excluded in inventory["excludedTestInputs"]:
        check(not (ROOT / excluded).exists(), "external test input included: " + excluded)
    check(not (ROOT / ".git").exists(), "nested Git metadata included")
    for native_dir in ("vendor/cloudflared", "vendor/ngrok-java"):
        check(not (ROOT / native_dir).exists(), "native checkout included")

    settings = (ROOT / "settings.gradle.kts").read_text(encoding="utf-8")
    modules = re.findall(r'include\(":([a-z0-9-]+)"\)', settings)
    check(set(modules) == {"app", "privacy", "privacy-benchmark", "compose-test-app", "e2e-tests"},
          "unexpected module graph")
    for module in modules:
        check((ROOT / module / "build.gradle.kts").is_file(), "missing module build script")

    configs = list((ROOT / "app/src").glob("*/res/xml*/accessibility_service_config.xml"))
    check(bool(configs), "missing accessibility configuration")
    for config in configs:
        check(ET.parse(config).getroot().get(ANDROID + "isAccessibilityTool") == "false",
              "general automation must not claim assistive status")
    manifest = ET.parse(ROOT / "app/src/main/AndroidManifest.xml")
    pairing = [a for a in manifest.findall("application/activity")
               if a.get(ANDROID + "name", "").endswith("GatewayPairingActivity")]
    check(len(pairing) == 1 and pairing[0].get(ANDROID + "taskAffinity") == "",
          "pairing activity task affinity changed")

    tools = ROOT / "app/src/main/kotlin/com/danielealbano/androidremotecontrolmcp/mcp/tools"
    annotation_text = (tools / "ToolEffectAnnotations.kt").read_text(encoding="utf-8")
    declared = re.findall(r'^\s*"([a-z_]+)",?\s*$', annotation_text, re.MULTILINE)
    check(len(declared) == 60 and len(set(declared)) == 60, "expected 60 unique effect-hint entries")
    check({"capture_screenshot", "type_text", "run_actions"} <= set(declared), "missing research primitives")
    check('toolName = TOOL_NAME' in (tools / "CaptureScreenshotHandler.kt").read_text(encoding="utf-8"),
          "missing clean-capture registration name")

    pins = json.loads((ROOT / "vendor/native-sources.json").read_text(encoding="utf-8"))
    check(pins["cloudflared"]["commit"] == "66587173e2cd5b2ea6d495e97aec6551e5e18c30", "cloudflared pin changed")
    check(pins["ngrok-java"]["commit"] == "f7f662ae3c9fddda282118a287bb94ad877d61e6", "ngrok pin changed")
    with zipfile.ZipFile(ROOT / "gradle/wrapper/gradle-wrapper.jar") as wrapper:
        check(wrapper.testzip() is None, "corrupt Gradle wrapper JAR")
        license_bytes = (ROOT / "notices/gradle-wrapper-LICENSE").read_bytes().replace(b"\r\n", b"\n")
        check(wrapper.read("META-INF/LICENSE").replace(b"\r\n", b"\n") == license_bytes,
              "wrapper license copy mismatch")
    print(json.dumps({
        "status": "passed",
        "copied_source_files": len(inventory["sourceFiles"]),
        "changed_or_new_from_upstream": sum(e["differsFromUpstream"] for e in inventory["sourceFiles"]),
        "modules": modules,
        "tool_hint_entries": len(declared),
        "accessibility_configs": len(configs),
        "network_used": False,
        "android_rebuild": False,
        "jvm_tests_run": False,
        "device_operations": False,
    }, indent=2))


if __name__ == "__main__":
    main()
