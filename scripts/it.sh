#!/usr/bin/env bash
#
# Run the full build including the Testcontainers integration tests.
#
# Testcontainers reads the Docker socket location and the Ryuk socket mount from the
# ENVIRONMENT only, so they cannot be fixed from inside the test code the way the API
# version is (see AbstractIntegrationTest). This script detects them and then hands off
# to Maven, so `scripts/it.sh` works on Docker Desktop, Colima, Rancher and plain Linux
# without anyone having to remember what their socket path is.
#
#   scripts/it.sh                 mvn verify (unit + integration)
#   scripts/it.sh -Dit.test=X     any extra arguments are passed straight to Maven
#
set -euo pipefail
cd "$(dirname "$0")/.."

# The build targets Java 21. An inherited JAVA_HOME pointing at an older JDK is the most
# common reason this fails on a machine that has several installed, so check it rather
# than trust it.
java_major() { "$1/bin/java" -version 2>&1 | head -1 | sed -E 's/.*"([0-9]+).*/\1/'; }
if [[ -z "${JAVA_HOME:-}" || "$(java_major "$JAVA_HOME")" != "21" ]]; then
  for c in /opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home \
           /usr/local/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home \
           /usr/lib/jvm/java-21-openjdk-amd64; do
    if [[ -x "$c/bin/java" ]]; then export JAVA_HOME="$c"; break; fi
  done
fi

if [[ -z "${DOCKER_HOST:-}" ]]; then
  for s in "$HOME/.colima/default/docker.sock" "$HOME/.rd/docker.sock" \
           "$HOME/.docker/run/docker.sock" /var/run/docker.sock; do
    [[ -S "$s" ]] && export DOCKER_HOST="unix://$s" && break
  done
fi

# Ryuk, the reaper container, bind-mounts the daemon socket. The path it must mount is the
# one INSIDE the VM, which is always /var/run/docker.sock, not the host-side path above.
export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE="${TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE:-/var/run/docker.sock}"

echo "JAVA_HOME=${JAVA_HOME:-<default>}"
echo "DOCKER_HOST=${DOCKER_HOST:-<default>}"
exec mvn -B verify "$@"
