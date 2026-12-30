#!/bin/sh
# Stands in for the program "postalign" in the unit tests, which then need
# neither postalign nor minimap2.
#
# Sierra calls postalign with one reference (-r) and a FASTA file on stdin. The
# FASTA names are the SHA-512 hashes of the sequences. This script answers with
# the output that was recorded for each sequence in
#
#   src/test/resources/postalign/<name of the reference>/<start of the hash>.json
#
# To record the output of new test sequences, set RECORD_POSTALIGN to the path
# of the real program and run the tests. This also needs minimap2 and python3.
# Existing records are kept; delete them to record them again.

set -eu

records=$(dirname "$0")/../resources/postalign
ref=
prev=
for arg in "$@"; do
    [ "$prev" = "-r" ] && ref=$arg
    prev=$arg
done
IFS= read -r name < "$ref"
folder=$records/${name#>Ref_}

input=$(mktemp)
trap 'rm -f "$input"' EXIT
cat > "$input"

# AlignmentFailureTest needs a failure
if grep -qx 'ACGTACGTACGT' "$input"; then
    echo "postalign failed on purpose" >&2
    exit 1
fi

if [ -n "${RECORD_POSTALIGN:-}" ]; then
    mkdir -p "$folder"
    "$RECORD_POSTALIGN" "$@" < "$input" | python3 -c '
import json, os, sys
for item in json.load(sys.stdin):
    path = os.path.join(sys.argv[1], item["Name"][:16] + ".json")
    if not os.path.exists(path):
        with open(path + str(os.getpid()), "w") as fp:
            json.dump(item, fp, separators=(",", ":"))
            fp.write("\n")
        os.rename(path + str(os.getpid()), path)
' "$folder"
fi

sep='['
while IFS= read -r line; do
    case $line in '>'*) ;; *) continue ;; esac
    hash=$(printf %.16s "${line#>}")
    if [ ! -f "$folder/$hash.json" ]; then
        echo "No postalign output is recorded for the sequence $hash" \
            "(see src/testFixtures/postalign/replay.sh)" >&2
        exit 1
    fi
    printf %s "$sep"
    cat "$folder/$hash.json"
    sep=,
done < "$input"
[ "$sep" = ',' ] || printf '['
echo ']'
