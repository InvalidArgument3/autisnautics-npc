#!/usr/bin/env bash
# Run only the isolated GameTest server. No Prism client, updater or normal world.
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ $# != 2 ]]; then
    echo "Usage: $0 MINECRAFT_DIRECTORY PACK_REPOSITORY" >&2
    exit 2
fi
mkdir -p run-fullpack
exec 9>run-fullpack/test.lock
flock -n 9 || { echo "Full pack test already active" >&2; exit 1; }
python3 tools/stage_fullpack.py "$1" "$2"
stamp=$(date +%Y%m%d-%H%M%S)
if [[ -d run-fullpack/world ]]; then
    mv run-fullpack/world "run-fullpack/world-$stamp"
fi
log="run-fullpack/test-$stamp.log"
echo "Headless output in $log"
# Both phases must use the same staged world and hold the same test lock.
if [[ "${NPC_RETEST:-}" == deliveryrestart ]]; then
    for phase in save resume; do
        log="run-fullpack/test-$stamp-$phase.log"
        echo "Delivery restart $phase in $log"
        NPC_DELIVERY_RESTART="$phase" ./gradlew --project-cache-dir .gradle-fullpack -PfullPack test jar runGameTestServer >"$log" 2>&1
        grep -Fxq 'NPC_TEST_PASSED deliveryrestart' "$log"
        grep -F "NPC_RESTART_$phase " "$log"
        grep -F 'All 1 required tests passed' "$log"
    done
    exit 0
fi
result=0
./gradlew --project-cache-dir .gradle-fullpack -PfullPack test jar runGameTestServer >"$log" 2>&1 || result=$?
grep -E 'NPC_TEST_FAILED|GAME TESTS COMPLETE|All [0-9]+ required tests passed|Encountered an unexpected exception|FATAL' "$log" || true
if (( result )); then
    tail -n 16 "$log"
    exit "$result"
fi
# NeoForge can return success after a loader failure without starting any tests.
grep -qE 'All [1-9][0-9]* required tests passed' "$log"
if [[ -n "${NPC_RETEST:-}" ]]; then
    grep -q 'NPC_RETEST selected' "$log"
    IFS=, read -ra tests <<< "${NPC_RETEST,,}"
    for test in "${tests[@]}"; do
        grep -Fxq "NPC_TEST_PASSED $test" "$log"
    done
    exit 0
fi
grep -q 'NPC_TEST_PASSED packequipment' "$log"
grep -q 'NPC_TEST_PASSED bakescakefromfarm' "$log"
grep -q 'NPC_TEST_PASSED terminalandcraftingterminalsharegrid' "$log"
