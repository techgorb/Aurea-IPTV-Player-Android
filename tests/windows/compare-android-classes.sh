#!/usr/bin/env bash
# Lists the Android app's classes whose compiled code differs between two checkouts.
# Used while shared code moves into core/: a moved file must compile to the same code.
# Usage: compare-android-classes.sh <checkout before> <checkout after>
# Both must have run :app:compileReleaseKotlin.
set -euo pipefail

work=$(mktemp -d)
dump() { # <checkout> <name>
  mkdir -p "$work/$2/classes"
  local found=0 dir
  for dir in "$1/app/build/tmp/kotlin-classes/release" "$1/core/build/classes/kotlin/main"; do
    [ -d "$dir" ] && cp -r "$dir/." "$work/$2/classes/" && found=1
  done
  [ "$found" = 1 ] || { echo "No compiled classes in $1"; exit 1; }
  # One text block per class. Constant numbers (#12) depend on table order, not on behaviour.
  (cd "$work/$2/classes" && find . -name '*.class' | sort | xargs -n 200 -P 4 sh -c \
    'javap -c -p "$@" | sed -E "s/#[0-9]+//g; s/[[:space:]]+/ /g" > "../part-$(echo "$1" | md5sum | cut -c1-12).txt"' sh)
}
dump "$1" before
dump "$2" after

python3 - "$work" <<'PY'
import glob, re, sys
def load(side):
    out = {}
    for path in glob.glob(f"{sys.argv[1]}/{side}/part-*.txt"):
        for block in re.split(r"(?m)^ ?Compiled from ", open(path).read()):
            if "{" in block:
                head = block.split("{", 1)[0]
                out[re.search(r"(?:class|interface) ([\w.$]+)", head).group(1)] = block
    return out
before, after = load("before"), load("after")
print(f"{len(before)} classes before, {len(after)} after")
same = [c for c in before if after.get(c) == before[c]]
print(f"{len(same)} identical")
for title, names in (("Changed", [c for c in before if c in after and after[c] != before[c]]),
                     ("Missing", before.keys() - after.keys()), ("Added", after.keys() - before.keys())):
    for name in sorted(names): print(f"{title}: {name}")
if len(before) < 100: sys.exit("Too few classes were read; the comparison means nothing.")
PY
