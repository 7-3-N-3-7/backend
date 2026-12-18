#!/bin/sh
# entrypoint-secrets.sh
# Reads all files in /run/secrets/ and exports their contents as environment variables
# (both original filename and UPPERCASE so placeholders like ${BFF_HMAC_SECRET} resolve cleanly).

if [ -d "/run/secrets" ]; then
  for secret in /run/secrets/*; do
    if [ -f "$secret" ]; then
      secret_name=$(basename "$secret")
      secret_value=$(cat "$secret")
      secret_name_upper=$(printf '%s' "$secret_name" | tr '[:lower:]' '[:upper:]')
      export "$secret_name"="$secret_value"
      if [ "$secret_name_upper" != "$secret_name" ]; then
        export "$secret_name_upper"="$secret_value"
      fi
    fi
  done
fi

# Execute the main container command
exec "$@"
