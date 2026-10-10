#!/usr/bin/env bash
# Full Gradle test gate for one checkout, INCLUDING the @Tag("docker") Testcontainers tests.
#
#   gradle-docker.sh <checkout-dir> [extra gradle args...]
#
# HOST-SPECIFIC WRAPPER. On the reference host the build user is not in the `docker`
# group, so the Gradle process is started through
#     sudo -n -u <user> -g docker env HOME=... PATH=... ./gradlew ...
# which keeps the process owned by the build user (no root-owned files in ~/.gradle)
# while granting the docker group for Testcontainers. On a machine where your user can
# already talk to Docker, set PARITY_DOCKER_WRAP=0 and the command runs directly.
#
# The run is serialised with flock on $PARITY_LOCK_DIR/gradle-$PARITY_GRADLE_LOCK.lock
# and uses the low-footprint flags the shared host requires.
#
# Output: $PARITY_OUT/<label>/gradle-test.log and gradle-summary.txt (totals + failing
# tests, parsed from the JUnit XML reports). Label defaults to the checkout basename.
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=lib.sh
source "$HERE/lib.sh"

CHECKOUT="${1:?usage: gradle-docker.sh <checkout-dir> [gradle args]}"; shift || true
CHECKOUT="$(cd "$CHECKOUT" && pwd)"
LABEL="${PARITY_LABEL:-$(basename "$CHECKOUT")}"
OUT="$PARITY_OUT/$LABEL"; mkdir -p "$OUT"
LOCK="$PARITY_LOCK_DIR/gradle-${PARITY_GRADLE_LOCK:-base}.lock"

ARGS=("$@")
if [[ ${#ARGS[@]} -eq 0 ]]; then
  ARGS=(test --continue)
fi

cd "$CHECKOUT/src"
# Stale results from a previous run would be summarised as if they were this run's.
find . -path '*/build/test-results/test' -type d -prune -exec rm -rf {} + 2>/dev/null || true

CMD=(flock "$LOCK" ./gradlew "${ARGS[@]}" --no-daemon --max-workers=2 -Dorg.gradle.jvmargs=-Xmx1g
     -x :frontend:npmInstall -x :frontend:npmBuild -x :sboot:copyFrontend)
# :sboot:copyFrontend is excluded too: after stack.sh built a jar WITH the frontend,
# src/frontend/build exists and Gradle's task validation fails copyFrontend when
# npmBuild is skipped. Tests never need the static bundle (same as a clean checkout).
echo "[gradle-docker] $(date -u +%FT%TZ) checkout=$CHECKOUT args=${ARGS[*]}" | tee "$OUT/gradle-test.log"
start=$(date +%s)
if [[ "${PARITY_DOCKER_WRAP:-1}" == "1" ]]; then
  sudo -n -u "$(id -un)" -g docker env HOME="$HOME" PATH="$PATH" "${CMD[@]}" >>"$OUT/gradle-test.log" 2>&1
else
  "${CMD[@]}" >>"$OUT/gradle-test.log" 2>&1
fi
rc=$?
echo "[gradle-docker] exit=$rc elapsed=$(( $(date +%s) - start ))s" | tee -a "$OUT/gradle-test.log"
python3 "$HERE/junit_summary.py" "$CHECKOUT/src" | tee "$OUT/gradle-summary.txt"
exit $rc
