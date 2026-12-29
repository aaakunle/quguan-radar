#!/usr/bin/env sh
cd "$(dirname "$0")" || exit 1
if [ ! -d node_modules ]; then
  npm install --no-audit --no-fund || exit 1
fi
exec node server/index.js "$@"
