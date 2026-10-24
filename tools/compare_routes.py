"""Run the same regression cases and benchmark against a historical planner.

Usage: python tools/compare_routes.py [git-ref]
The reference must come after the planner moved into core/: older ones live in classes that no longer exist.
The planner and what it is entangled with (dev.ski.core.route, dev.ski.core.map) are copied whole from the
reference into dev.ski.core.reference.*, so the two run side by side on what else core/ shares between them.
Generated Java sources and Gradle configuration stay under build/.
"""

import os
from pathlib import Path
import re
import shutil
import subprocess
import sys


root = Path(__file__).resolve().parents[1]
reference = sys.argv[1] if len(sys.argv) > 1 else "HEAD"
copied = ["route", "map"]
main = "core/src/main/java/dev/ski/core"


def renamed(text):
    return re.sub(r"\bdev\.ski\.core\.(" + "|".join(copied) + r")\b", r"dev.ski.core.reference.\1", text)


generated = root / "build" / "route-reference"
shutil.rmtree(generated, ignore_errors=True)
for name in copied:
    listed = subprocess.check_output(
        ["git", "ls-tree", "--name-only", f"{reference}:{main}/{name}"], cwd=root, encoding="utf-8",
    ).split()
    package = generated / "dev" / "ski" / "core" / "reference" / name
    package.mkdir(parents=True, exist_ok=True)
    for file in listed:
        if file.endswith(".java"):
            source = subprocess.check_output(["git", "show", f"{reference}:{main}/{name}/{file}"], cwd=root, encoding="utf-8")
            (package / file).write_text(renamed(source), encoding="utf-8")
tests = (root / "core/src/test/java/dev/ski/core/route/RouteTest.java").read_text(encoding="utf-8")
(generated / "dev" / "ski" / "core" / "reference" / "route" / "RouteTest.java").write_text(renamed(tests), encoding="utf-8")
init = root / "build" / "route-reference.gradle"
source_dir = generated.as_posix().replace("'", "\\'")
init.write_text(
    "gradle.projectsEvaluated {\n"
    f"    gradle.rootProject.project(':core').sourceSets.test.java.srcDir('{source_dir}')\n"
    "}\n", encoding="utf-8",
)
environment = os.environ.copy()
if "JAVA_HOME" not in environment:
    properties = (root / "gradle.properties").read_text(encoding="utf-8")
    java = re.search(r"^org.gradle.java.home=(.+)$", properties, re.MULTILINE)
    if java:
        environment["JAVA_HOME"] = java.group(1).strip()
command = [str(root / ("gradlew.bat" if os.name == "nt" else "gradlew")),
           "-I", str(init), ":core:test",
           "--tests", "dev.ski.core.route.RouteTest", "--tests", "dev.ski.core.reference.route.RouteTest",
           "-PskiRouteBenchmark", "--rerun-tasks", "--console=plain"]
raise SystemExit(subprocess.call(command, cwd=root, env=environment))
