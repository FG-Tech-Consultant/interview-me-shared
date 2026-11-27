#!/usr/bin/env bash
set -euo pipefail

# ─── Configuration ───────────────────────────────────────────────────
IMAGE_NAME="interview-me"
IMAGE_TAG="${1:-latest}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

cd "${SCRIPT_DIR}"

# ─── Check if local JDK is available ────────────────────────────────
if command -v java &>/dev/null && java -version 2>&1 | grep -q "21"; then
    echo "▸ Local JDK 21 found — building JAR locally for faster Docker build..."
    ./gradlew :sboot:bootJar -x test --no-daemon

    JAR_FILE=$(find sboot/build/libs -name "sboot-*.jar" ! -name "*-plain.jar" 2>/dev/null | head -1)
    if [[ -z "${JAR_FILE}" ]]; then
        echo "✗ ERROR: JAR not found after build"
        exit 1
    fi
    echo "▸ JAR built: $(basename "${JAR_FILE}")"
else
    echo "▸ No local JDK 21 — Docker multi-stage build will compile everything"
fi

# ─── Build Docker image ─────────────────────────────────────────────
# 2026-09-25: on the VPS the daemon socket is root-only and ~/.docker/buildx is
# root-owned (earlier sudo builds), so a plain `docker build` dies with
# "open ~/.docker/buildx/.lock: permission denied" AFTER the jar is built.
# Fall back to sudo when the current user cannot talk to the daemon.
DOCKER="docker"
if ! docker info >/dev/null 2>&1; then
    echo "▸ docker daemon not reachable as $(id -un) — using sudo"
    DOCKER="sudo docker"
fi
echo "▸ Building Docker image: ${IMAGE_NAME}:${IMAGE_TAG}"
${DOCKER} build -t "${IMAGE_NAME}:${IMAGE_TAG}" .
${DOCKER} tag "${IMAGE_NAME}:${IMAGE_TAG}" "${IMAGE_NAME}:latest"

echo "✓ Image built successfully: ${IMAGE_NAME}:${IMAGE_TAG} (also tagged :latest)"
echo ""
echo "  Run with:  docker compose up -d"
