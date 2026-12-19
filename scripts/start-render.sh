#!/bin/sh
set -eu

case "${RENDER_DATABASE_URL:-}" in
  postgresql://?*@?*/*) ;;
  *)
    printf '%s\n' 'Render internal PostgreSQL URL is required.' >&2
    exit 1
    ;;
esac

# Render supplies credentials separately. Keep them out of the JDBC URL and startup logs.
export SPRING_DATASOURCE_URL="jdbc:postgresql://${RENDER_DATABASE_URL##*@}?sslmode=require"
unset RENDER_DATABASE_URL

exec java -XX:MaxRAMPercentage=50 -XX:+ExitOnOutOfMemoryError -jar /app/retrochat.jar
