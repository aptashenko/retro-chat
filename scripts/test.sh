#!/usr/bin/env bash
set -euo pipefail

root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
mode="${1:-}"
if [[ $# -gt 0 ]]; then
    shift
fi

run_maven() {
    mvn -B -ntp -f "$root/backend/pom.xml" "$@"
}

run_frontend() {
    (
        cd -- "$root/frontend"
        npm run "$@"
    )
}

check_flyway_report() {
    local migrations="$root/backend/src/main/resources/db/migration"
    local migration_files=""
    if [[ -d "$migrations" ]]; then
        migration_files="$(find "$migrations" -type f -name '*.sql' -print)"
    fi
    if [[ -z "$migration_files" ]]; then
        echo "N/A: no Flyway SQL migrations"
        return
    fi

    python3 - "$root/backend/target/failsafe-reports" <<'PY'
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

reports = Path(sys.argv[1]).glob("TEST-*.xml")
for report in reports:
    if report.stem[5:].rsplit(".", 1)[-1] != "FlywayMigrationIT":
        continue
    suite = ET.parse(report).getroot()
    tests = suite.findall("testcase")
    if tests and all(test.find("skipped") is None for test in tests):
        print("FlywayMigrationIT executed successfully")
        sys.exit(0)
sys.exit("Flyway migrations require an executed FlywayMigrationIT suite")
PY
}

case "$mode" in
    backend-unit)
        run_maven test "$@"
        ;;
    backend-integration)
        run_maven verify -DskipUnitTests=true "$@"
        ;;
    frontend)
        run_frontend test -- "$@"
        ;;
    frontend-e2e)
        run_frontend test:e2e -- "$@"
        ;;
    ci)
        if [[ $# -ne 0 ]]; then
            echo "CI runs the full suite without test filters." >&2
            exit 2
        fi
        run_maven clean verify
        if ! compgen -G "$root/backend/target/surefire-reports/TEST-*.xml" >/dev/null; then
            echo "N/A: no backend unit test reports"
        fi
        if ! compgen -G "$root/backend/target/failsafe-reports/TEST-*.xml" >/dev/null; then
            echo "N/A: no backend integration test reports"
        fi
        check_flyway_report
        if [[ -f "$root/frontend/package.json" ]]; then
            run_frontend test
            if [[ -d "$root/frontend/tests/e2e" ]]; then
                run_frontend test:e2e
            else
                echo "N/A: frontend/tests/e2e is absent"
            fi
        else
            echo "N/A: frontend/package.json is absent"
        fi
        ;;
    *)
        echo "Usage: $0 {backend-unit|backend-integration|frontend|frontend-e2e|ci} [test options]" >&2
        exit 2
        ;;
esac
