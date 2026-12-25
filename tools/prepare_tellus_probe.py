"""Stage the unchanged Tellus classes for Loom 1.10's development remapper."""
from pathlib import Path
from zipfile import ZipFile
import os
import re
import sys

root = Path(__file__).resolve().parents[1]
default_jar = os.environ.get('TELLUS_JAR')
if len(sys.argv) > 1:
    source = Path(sys.argv[1])
elif default_jar:
    source = Path(default_jar)
else:
    raise SystemExit('Pass the Tellus JAR path as the first argument or set TELLUS_JAR.')
target = root / 'build/tellus-probe/Tellus-fabric-dev.jar'
target.parent.mkdir(parents=True, exist_ok=True)
with ZipFile(source) as original, ZipFile(target, 'w') as staged:
    for entry in original.infolist():
        data = original.read(entry.filename)
        if entry.filename == 'META-INF/MANIFEST.MF':
            # Loom rejects the producer's version before inspecting its intermediary bytecode.
            data = re.sub(rb'(?m)^Fabric-Loom-Version: [^\r\n]*\r?\n', b'', data)
        staged.writestr(entry, data)
        if entry.filename.startswith('META-INF/jars/') and entry.filename.endswith('.jar'):
            # Loom's development classpath does not load the producer's nested runtime libraries.
            library = target.parent / 'libraries' / Path(entry.filename).name
            library.parent.mkdir(parents=True, exist_ok=True)
            library.write_bytes(data)
print(target)
