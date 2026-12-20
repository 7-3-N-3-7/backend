#!/bin/sh
# entrypoint-secrets.sh (POSIX /bin/sh for Alpine/minimal images; keep synced across scripts/, backend/, and frontend/)
# Reads all files in /run/secrets/ and exports their contents as environment variables
# (both original filename and UPPERCASE so placeholders like ${BFF_HMAC_SECRET} resolve cleanly).

if [ -d "/run/secrets" ]; then
  for secret in /run/secrets/*; do
    # [ -f ] guards against the literal unexpanded glob when /run/secrets is empty.
    if [ -f "$secret" ]; then
      secret_name=$(basename "$secret")
      # Command substitution intentionally strips trailing newlines (critical for HMAC/DB keys).
      secret_value=$(cat "$secret")
      secret_name_upper=$(printf '%s' "$secret_name" | tr '[:lower:]' '[:upper:]')
      export "$secret_name"="$secret_value"
      if [ "$secret_name_upper" != "$secret_name" ]; then
        export "$secret_name_upper"="$secret_value"
      fi
    fi
  done
fi

# Replace shell with the main container process so the app owns PID 1 and receives SIGTERM gracefully.
exec "$@"
