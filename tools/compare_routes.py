"""Run the same regression cases and benchmark against a historical planner.

Usage: python tools/compare_routes.py [git-ref]
The reference must come after the package refactor: older planners name classes that no longer exist.
The copy is renamed whole, so it compiles only while no other class shares Route's nested types;
today the predictions extend Route.Guess, and the copy needs those edges cut by hand first.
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
source = subprocess.check_output(
    ["git", "show", f"{reference}:common/src/main/java/dev/ski/route/Route.java"],
    cwd=root, encoding="utf-8",
)
generated = root / "build" / "route-reference"
shutil.rmtree(generated, ignore_errors=True)
package = generated / "dev" / "ski" / "route"
package.mkdir(parents=True, exist_ok=True)
(package / "RouteReference.java").write_text(
    re.sub(r"\bRoute\b", "RouteReference", source), encoding="utf-8",
)
tests = (root / "fabric/src/test/java/dev/ski/route/RouteTest.java").read_text(encoding="utf-8")
(package / "RouteReferenceTest.java").write_text(
    re.sub(r"\bRoute\b", "RouteReference", tests).replace("class RouteTest", "class RouteReferenceTest"),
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
           "-I", str(init), ":fabric:test", "--tests", "dev.ski.route.Route*Test",
           "-PskiRouteBenchmark", "--rerun-tasks", "--console=plain"]
raise SystemExit(subprocess.call(command, cwd=root, env=environment))
