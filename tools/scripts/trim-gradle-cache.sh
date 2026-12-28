#!/usr/bin/env bash
# Run by .github/actions/trim-gradle-cache, which says why.
set -euo pipefail

shared="${GRADLE_RO_DEP_CACHE:-}/modules-2/files-2.1"

# In a container job the Gradle User Home can sit in root's home instead of $HOME.
for home in "${GRADLE_USER_HOME:-}" "$HOME/.gradle" /root/.gradle; do
  if [ -z "$home" ] || [ ! -d "$home/caches" ]; then continue; fi
  find "$home/caches" -maxdepth 2 -type d -name 'transforms*' -prune -print -exec rm -rf {} +

  own="$home/caches/modules-2/files-2.1"
  if [ -n "${GRADLE_RO_DEP_CACHE:-}" ] && [ -d "$shared" ] && [ -d "$own" ]; then
    # The path of a file holds its checksum, so the same path is the same file.
    LC_ALL=C comm -12 <(cd "$shared" && find . -type f | LC_ALL=C sort) <(cd "$own" && find . -type f | LC_ALL=C sort) |
      (cd "$own" && tr '\n' '\0' | xargs -0 rm -f)
    find "$own" -mindepth 1 -type d -empty -delete
    echo "Left in $own: $(find "$own" -type f | wc -l) files"
  fi
done
