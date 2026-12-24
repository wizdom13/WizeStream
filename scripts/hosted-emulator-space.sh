#!/usr/bin/env bash
# Only the disposable GitHub Ubuntu image has these unused toolchains.
set -euo pipefail
if [[ ${RUNNER_ENVIRONMENT:-} != github-hosted || ${RUNNER_OS:-} != Linux ]]; then
    echo 'This step requires a GitHub-hosted Linux runner.' >&2
    exit 1
fi

case "${1:-}" in
    prepare)
        df -h "$HOME"
        sudo rm -rf -- /usr/share/dotnet /usr/local/.ghcup /opt/ghc /opt/hostedtoolcache/CodeQL /usr/share/swift
        df -h "$HOME"
        ;;
    check)
        # Allow for the system image download and a ~7.4 GB userdata partition.
        df -h "$HOME"
        free -h
        available=$(df -Pk "$HOME" | awk 'NR == 2 {print $4}')
        if [[ ! $available =~ ^[0-9]+$ ]] || (( available < 12 * 1024 * 1024 )); then
            echo '::error::Less than 12 GiB available for the Android system image and emulator. Check disk usage above.'
            exit 1
        fi
        ;;
    *)
        echo "Usage: $0 prepare|check" >&2
        exit 2
        ;;
esac
