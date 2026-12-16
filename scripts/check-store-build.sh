#!/usr/bin/env bash
# Proves the store build (Indus Appstore, Google Play) doesn't declare the GitHub build's extra
# permission (WRITE_SECURE_SETTINGS, for the helper's self-repair). With --github, also checks the
# GitHub build does declare it, so a broken check can't pass silently.
#
# Usage: scripts/check-store-build.sh <store .apk> [--github <github .apk>]
set -euo pipefail

GITHUB_ONLY_PERMISSIONS=(android.permission.WRITE_SECURE_SETTINGS android.permission.SEND_SMS)
BT="$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)"

store=""; github=""
while (($#)); do
  case "$1" in
    --github) github="$2"; shift 2 ;;
    *) store="$1"; shift ;;
  esac
done
[ -n "$store" ] || { echo "usage: $0 <store .apk> [--github <github .apk>]" >&2; exit 2; }

perms() { "$BT/aapt2" dump permissions "$1"; }

fail=0
for p in "${GITHUB_ONLY_PERMISSIONS[@]}"; do
  if perms "$store" | grep -qF "'$p'"; then echo "::error::$(basename "$store") (store build) declares $p"; fail=1; fi
  if [ -n "$github" ] && ! perms "$github" | grep -qF "'$p'"; then
    echo "::error::$(basename "$github") (GitHub build) doesn't declare $p, so this check proves nothing"; fail=1
  fi
done
[ "$fail" = 0 ] && echo "Store build has none of the GitHub-only permissions."
exit "$fail"
