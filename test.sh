#!/usr/bin/env bash
# Runs every test against a throwaway Crescode. Needs Docker, JDK 25 and the Crescode sources
# (CRESCODE_DIR, by default ../crescode). Arguments go to Gradle, such as -PidePath=/opt/clion.
set -euo pipefail
cd "$(dirname "$0")"
crescode=$(realpath "${CRESCODE_DIR:-../crescode}")
export CRESCODE_PORT=8093 CRESCODE_URL=http://127.0.0.1:8093
compose() { docker compose -p crescode-jetbrains-test --project-directory "$crescode" "$@"; }
trap 'compose down -v --rmi local >/dev/null 2>&1 || true' EXIT
compose up -d --build --wait >/dev/null 2>&1 & server=$!
options=()
for argument in "$@"; do [[ $argument == -* ]] && options+=("$argument"); done
./gradlew testClasses prepareTestSandbox --console=plain -q "${options[@]}"
wait "$server"
./gradlew test --rerun --console=plain "$@"
