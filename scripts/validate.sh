#!/usr/bin/env bash
set -euo pipefail

root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"

check_backend() {
    local workspace="$1"
    shift
    mvn -B -ntp -f "$workspace/backend/pom.xml" spotless:check checkstyle:check "$@"
}

check_frontend() {
    (
        cd -- "$1/frontend"
        npm run format:check
        npm run lint
        npm run typecheck
    )
}

check_frontend_if_present() {
    local workspace="$1"
    if [[ -f "$workspace/frontend/package.json" ]]; then
        (cd -- "$workspace/frontend" && npm ci)
        check_frontend "$workspace"
    else
        echo "N/A: frontend/package.json is absent"
    fi
}

check_staged() {
    cd -- "$root"
    git diff --cached --check
    if ! command -v gitleaks >/dev/null; then
        echo "Gitleaks is required for staged secret scanning. See docs/testing.md." >&2
        return 1
    fi
    gitleaks git --staged --redact=100 --no-banner .

    local backend_changes frontend_changes
    backend_changes="$(git diff --cached --no-renames --name-only -- backend/src backend/pom.xml backend/checkstyle.xml)"
    frontend_changes="$(git diff --cached --no-renames --name-only -- frontend ':(exclude)frontend/AGENTS.md')"
    if [[ -z "$backend_changes" && -z "$frontend_changes" ]]; then
        echo "N/A: no staged backend or frontend code or build changes"
        return
    fi

    snapshot="$(mktemp -d "${TMPDIR:-/tmp}/retrochat-index.XXXXXXXX")"
    trap 'rm -rf -- "$snapshot"' EXIT
    git checkout-index --all --prefix="$snapshot/"
    if [[ -n "$backend_changes" ]]; then
        check_backend "$snapshot" test-compile
    fi
    if [[ -n "$frontend_changes" ]]; then
        check_frontend_if_present "$snapshot"
    fi
}

case "${1:-}" in
    pre-commit)
        check_staged
        ;;
    backend)
        check_backend "$root" test-compile
        ;;
    frontend)
        check_frontend "$root"
        ;;
    ci)
        docker run --rm --volume "$root:/repo:ro" ghcr.io/gitleaks/gitleaks:v8.30.1 \
            dir --redact=100 --no-banner /repo
        check_backend "$root"
        check_frontend_if_present "$root"
        "$root/scripts/test.sh" ci
        if [[ -f "$root/frontend/package.json" ]]; then
            (cd -- "$root/frontend" && npm run build)
        fi
        mvn -B -ntp -f "$root/backend/pom.xml" \
            org.cyclonedx:cyclonedx-maven-plugin:2.9.1:makeBom \
            -DoutputFormat=json -DincludeTestScope=true
        docker run --rm --volume "$root:/repo:ro" --entrypoint sh aquasec/trivy:0.77.0 -ec '
            trivy sbom --no-progress --scanners vuln --severity CRITICAL --exit-code 1 /repo/backend/target/bom.json
            if [ -f /repo/frontend/package-lock.json ]; then
                trivy fs --no-progress --scanners vuln --severity CRITICAL --exit-code 1 \
                    --skip-dirs /repo/frontend/node_modules,/repo/frontend/.nuxt,/repo/frontend/.output /repo/frontend
            fi
        '
        ;;
    *)
        echo "Usage: $0 {pre-commit|backend|frontend|ci}" >&2
        exit 2
        ;;
esac
