"""Run the same regression cases and benchmark against a historical planner.

Usage: python tools/compare_routes.py [git-ref]
Generated Java sources and Gradle configuration stay under build/.
"""

import os
from pathlib import Path
import re
import subprocess
import sys


root = Path(__file__).resolve().parents[1]
reference = sys.argv[1] if len(sys.argv) > 1 else "4e82a58"
source = subprocess.check_output(
    ["git", "show", f"{reference}:common/src/main/java/dev/ski/SkiRoute.java"],
    cwd=root, encoding="utf-8",
)
generated = root / "build" / "route-reference"
package = generated / "dev" / "ski"
package.mkdir(parents=True, exist_ok=True)
(package / "SkiRouteReference.java").write_text(
    re.sub(r"\bSkiRoute\b", "SkiRouteReference", source), encoding="utf-8",
)
tests = (root / "fabric/src/test/java/dev/ski/SkiRouteTest.java").read_text(encoding="utf-8")
(package / "SkiRouteReferenceTest.java").write_text(
    re.sub(r"\bSkiRoute\b", "SkiRouteReference", tests).replace("class SkiRouteTest", "class SkiRouteReferenceTest"),
    encoding="utf-8",
)
init = root / "build" / "route-reference.gradle"
source_dir = generated.as_posix().replace("'", "\\'")
init.write_text(
    "gradle.projectsEvaluated {\n"
    f"    gradle.rootProject.project(':fabric').sourceSets.test.java.srcDir('{source_dir}')\n"
    "}\n", encoding="utf-8",
)
environment = os.environ.copy()
if "JAVA_HOME" not in environment:
    properties = (root / "gradle.properties").read_text(encoding="utf-8")
    java = re.search(r"^org.gradle.java.home=(.+)$", properties, re.MULTILINE)
    if java:
        environment["JAVA_HOME"] = java.group(1).strip()
command = [str(root / ("gradlew.bat" if os.name == "nt" else "gradlew")),
           "-I", str(init), ":fabric:test", "--tests", "dev.ski.SkiRoute*Test",
           "-PskiRouteBenchmark", "--rerun-tasks", "--console=plain"]
raise SystemExit(subprocess.call(command, cwd=root, env=environment))
