#!/usr/bin/env python3
"""Check the accessibility declaration compiled into an APK using Android aapt2."""

import argparse
import re
import subprocess
import zipfile


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk")
    parser.add_argument("--aapt2", default="aapt2")
    args = parser.parse_args()
    with zipfile.ZipFile(args.apk) as apk:
        configs = [name for name in apk.namelist()
                   if re.fullmatch(r"res/xml(?:-[^/]+)?/accessibility_service_config\.xml", name)]
    if "res/xml/accessibility_service_config.xml" not in configs:
        raise SystemExit("FAIL: APK is missing its base accessibility service configuration")
    for config in configs:
        result = subprocess.run(
            [args.aapt2, "dump", "xmltree", args.apk, "--file", config],
            check=True,
            capture_output=True,
            text=True,
        )
        declarations = [line.split("=", 1)[1].strip() for line in result.stdout.splitlines()
                        if re.search(r"\bandroid:isAccessibilityTool\b", line)]
        if len(declarations) != 1:
            raise SystemExit("FAIL: expected one isAccessibilityTool declaration in " + config)
        value = declarations[0]
        if value != "false" and not re.fullmatch(r"\(type 0x12\)0x0+", value):
            raise SystemExit("FAIL: packaged assistive-tool status in " + config + ": " + value)
        print("PASS: " + config + " declares isAccessibilityTool=false")


if __name__ == "__main__":
    main()
