#!/usr/bin/env bash
# Moves the restored set of dependencies into the Gradle User Home and tells Gradle to read it there. Run by
# .github/actions/shared-dependencies, which sets MATCHED_KEY when a whole set was restored.
#
# It has to be a real folder inside the Gradle User Home. Kotlin/Native takes the libraries under that folder for
# finished ones and caches all others file by file, like our own code, which kotlinx.coroutines does not survive: the
# debug test binaries then fail to link (https://youtrack.jetbrains.com/issue/KT-86264). A symlink does not help,
# because the compiler compares real paths.
set -euo pipefail

restored=".gradle/shared-dependencies"

if [ -z "${MATCHED_KEY:-}" ]; then
  rm -rf "$restored"
  exit 0
fi

# Gradle takes the home from the user's account. In a container job $HOME is another folder.
if [ -n "${GRADLE_USER_HOME:-}" ]; then
  gradle_home="$GRADLE_USER_HOME"
elif command -v getent > /dev/null; then
  gradle_home="$(getent passwd "$(id -u)" | cut -d: -f6)/.gradle"
else
  gradle_home="$HOME/.gradle"
fi

# Not under caches/: setup-gradle saves that folder, and restores nothing when it is there already.
shared="$gradle_home/shared-dependencies"
mkdir -p "$gradle_home"
rm -rf "$shared"
mv "$restored" "$shared"
echo "GRADLE_RO_DEP_CACHE=$shared" >> "$GITHUB_ENV"
