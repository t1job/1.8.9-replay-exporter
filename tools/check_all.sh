#!/bin/bash
# Run several checks, each with its own client, as many at once as fit: check_all.sh "name|samples" ...
cd "$(dirname "$0")/.." || exit 1
. tools/slots.sh
mkdir -p test-data/logs; names=()
for a in "$@"; do
  name=${a%%|*}; names+=("$name"); slot
  tools/check.sh "$name" "${a#*|}" > "test-data/logs/$name.txt" 2>&1 & sleep 6
done
wait; for name in "${names[@]}"; do cat "test-data/logs/$name.txt"; done
