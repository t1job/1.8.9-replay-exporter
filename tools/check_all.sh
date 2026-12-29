#!/bin/bash
# Run several checks at the same time, each with its own client: check_all.sh "name|samples" ...  (at most 3 at once)
cd "$(dirname "$0")/.." || exit 1
mkdir -p test-data/logs; n=0; names=()
for a in "$@"; do
  name=${a%%|*}; names+=("$name")
  tools/check.sh "$name" "${a#*|}" > "test-data/logs/$name.txt" 2>&1 &
  n=$((n + 1)); [ $((n % 3)) = 0 ] && wait
done
wait; for name in "${names[@]}"; do cat "test-data/logs/$name.txt"; done
