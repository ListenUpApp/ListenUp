#!/bin/sh
# Builds the shared Kotlin code for whichever platform Xcode is building: the "Compile Kotlin Framework" phase of both
# the iPhone and iPad app and the Apple TV app.
if [ "YES" = "$OVERRIDE_KOTLIN_BUILD_IDE_SUPPORTED" ]; then
  echo "Skipping Gradle build task invocation due to OVERRIDE_KOTLIN_BUILD_IDE_SUPPORTED environment variable set to \"YES\""
  exit 0
fi

if [ -n "${LISTENUP_SWIFT_EXPORT_CACHE_DIR:-}" ] && [ -f "$LISTENUP_SWIFT_EXPORT_CACHE_DIR/manifest.txt" ] && [ -d "$LISTENUP_SWIFT_EXPORT_CACHE_DIR/products" ]; then
  echo "Restoring cached Swift Export outputs from $LISTENUP_SWIFT_EXPORT_CACHE_DIR"
  mkdir -p "$BUILT_PRODUCTS_DIR"
  cp -R "$LISTENUP_SWIFT_EXPORT_CACHE_DIR/products/." "$BUILT_PRODUCTS_DIR/"
  exit 0
fi

# Resolve a JDK 25 for Gradle. Precedence: an inherited JAVA_HOME (CI's setup-java, or a
# contributor's shell), then /usr/libexec/java_home, then the Homebrew openjdk@25 path.
# This used to be an unconditional override with that Homebrew path, which broke every
# Intel-Mac / SDKMAN / Temurin / Xcode-bundled-JDK setup with "JAVA_HOME is set to an
# invalid directory". Candidates are version-checked rather than trusted: java_home
# happily returns a NEWER JDK when no 25 is registered, and this build pins 25
# (gradle/gradle-daemon-jvm.properties), so a wrong major fails loudly, not silently.
jdk_major_version() {
  [ -x "$1/bin/java" ] || return 1
  "$1/bin/java" -version 2>&1 | sed -n 's/.*version "\([0-9][0-9]*\).*/\1/p' | head -n 1
}
RESOLVED_JAVA_HOME=""
for candidate in "$JAVA_HOME" "$(/usr/libexec/java_home -v 25 2>/dev/null)" "/opt/homebrew/opt/openjdk@25/libexec/openjdk.jdk/Contents/Home"; do
  if [ -n "$candidate" ] && [ "$(jdk_major_version "$candidate")" = "25" ]; then
    RESOLVED_JAVA_HOME="$candidate"
    break
  fi
done
if [ -z "$RESOLVED_JAVA_HOME" ]; then
  echo "error: no JDK 25 found. Checked JAVA_HOME (${JAVA_HOME:-unset}), /usr/libexec/java_home -v 25, and the Homebrew openjdk@25 path. Install a JDK 25 or point JAVA_HOME at one." >&2
  exit 1
fi
JAVA_HOME="$RESOLVED_JAVA_HOME"
export JAVA_HOME

cd "$SRCROOT/../.."
if [ -n "${LISTENUP_SWIFT_EXPORT_CACHE_DIR:-}" ]; then
  BEFORE_LIST="$(mktemp)"
  AFTER_LIST="$(mktemp)"
  mkdir -p "$BUILT_PRODUCTS_DIR"
  ls -1 "$BUILT_PRODUCTS_DIR" | LC_ALL=C sort > "$BEFORE_LIST"
  ./gradlew :app:sharedLogic:embedSwiftExportForXcode || {
    rm -f "$BEFORE_LIST" "$AFTER_LIST"
    exit 1
  }
  ls -1 "$BUILT_PRODUCTS_DIR" | LC_ALL=C sort > "$AFTER_LIST"
  STAGE_DIR="${LISTENUP_SWIFT_EXPORT_CACHE_DIR}.staging.$$"
  rm -rf "$STAGE_DIR"
  mkdir -p "$STAGE_DIR/products"
  MANIFEST_TMP="$(mktemp)"
  comm -13 "$BEFORE_LIST" "$AFTER_LIST" > "$MANIFEST_TMP"
  rm -f "$BEFORE_LIST" "$AFTER_LIST"
  COPIED=0
  while IFS= read -r entry; do
    [ -z "$entry" ] && continue
    case "$entry" in
      ListenUp.app|*.appex) continue ;;
    esac
    if [ -e "$BUILT_PRODUCTS_DIR/$entry" ]; then
      cp -R "$BUILT_PRODUCTS_DIR/$entry" "$STAGE_DIR/products/"
      printf "%s\n" "$entry" >> "$STAGE_DIR/manifest.txt"
      COPIED=$((COPIED + 1))
    fi
  done < "$MANIFEST_TMP"
  rm -f "$MANIFEST_TMP"
  if [ "$COPIED" -eq 0 ]; then
    echo "error: LISTENUP_SWIFT_EXPORT_CACHE_DIR was set but embedSwiftExportForXcode added no entries to BUILT_PRODUCTS_DIR ($BUILT_PRODUCTS_DIR)" >&2
    rm -rf "$STAGE_DIR"
    exit 1
  fi
  mkdir -p "$(dirname "$LISTENUP_SWIFT_EXPORT_CACHE_DIR")"
  rm -rf "$LISTENUP_SWIFT_EXPORT_CACHE_DIR"
  mv "$STAGE_DIR" "$LISTENUP_SWIFT_EXPORT_CACHE_DIR"
  echo "Cached $COPIED Swift Export entries into $LISTENUP_SWIFT_EXPORT_CACHE_DIR"
else
  ./gradlew :app:sharedLogic:embedSwiftExportForXcode
fi
