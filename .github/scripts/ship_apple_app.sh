#!/usr/bin/env bash
# Archives one of our Apple apps and uploads it to TestFlight: ship_apple_app.sh <scheme> <iOS|tvOS>
#
# Apple-native build → upload. `xcodebuild -exportArchive` with destination=upload in
# ExportOptions.plist delivers the build to App Store Connect / TestFlight directly, authenticated
# by the ASC API key. `-allowProvisioningUpdates` lets xcodebuild manage signing via that key (no
# manual provisioning profile needed). No Ruby/Fastlane.
# A dry run swaps the destination to `export` and writes the signed app's identity and
# entitlements to the step summary instead.
#
# Environment: ASC_KEY_ID, ASC_ISSUER_ID, ASC_KEY_P8 (the .p8 key, base64), MARKETING_VERSION,
# BUILD_NUMBER, DRY_RUN (true or false), RUNNER_TEMP, GITHUB_STEP_SUMMARY.
set -euo pipefail

SCHEME="$1"
PLATFORM="$2"
cd "$(dirname "$0")/../../app/iosApp"

KEY_PATH="$RUNNER_TEMP/AuthKey.p8"
echo "$ASC_KEY_P8" | base64 -d > "$KEY_PATH"
SIGNING=(
  -authenticationKeyPath "$KEY_PATH"
  -authenticationKeyID "$ASC_KEY_ID"
  -authenticationKeyIssuerID "$ASC_ISSUER_ID"
  -allowProvisioningUpdates
)
ARCHIVE="$RUNNER_TEMP/$SCHEME.xcarchive"
EXPORT_DIR="$RUNNER_TEMP/$SCHEME-export"

case "$PLATFORM" in
  iOS) ARCHIVE_SIGNING=("${SIGNING[@]}") ;;
  # Signed at the export only. A development signature would need an Apple TV registered with the
  # team, and there are no entitlements for the archive to carry.
  tvOS) ARCHIVE_SIGNING=(CODE_SIGNING_ALLOWED=NO) ;;
  *) echo "::error::Unknown platform $PLATFORM."; exit 1 ;;
esac

xcodebuild archive \
  -scheme "$SCHEME" \
  -configuration Release \
  -destination "generic/platform=$PLATFORM" \
  -archivePath "$ARCHIVE" \
  "${ARCHIVE_SIGNING[@]}" \
  MARKETING_VERSION="$MARKETING_VERSION" \
  CURRENT_PROJECT_VERSION="$BUILD_NUMBER"

EXPORT_OPTIONS="ExportOptions.plist"
if [ "$DRY_RUN" = "true" ]; then
  EXPORT_OPTIONS="$RUNNER_TEMP/ExportOptions.dry-run.plist"
  cp ExportOptions.plist "$EXPORT_OPTIONS"
  plutil -replace destination -string export "$EXPORT_OPTIONS"
fi

xcodebuild -exportArchive \
  -archivePath "$ARCHIVE" \
  -exportOptionsPlist "$EXPORT_OPTIONS" \
  -exportPath "$EXPORT_DIR" \
  "${SIGNING[@]}"

if [ "$DRY_RUN" = "true" ]; then
  # What TestFlight would have received: the signing identity and entitlements of the app and every
  # extension. Expect Apple Distribution on both platforms and, on iOS, aps-environment production,
  # the app group, CarPlay audio and associated domains.
  unzip -q "$EXPORT_DIR"/*.ipa -d "$RUNNER_TEMP/$SCHEME-ipa"
  {
    echo "### $SCHEME signing dry run — not uploaded"
    find "$RUNNER_TEMP/$SCHEME-ipa/Payload" -maxdepth 3 \( -name '*.app' -o -name '*.appex' \) | while read -r bundle; do
      echo
      echo "#### $(basename "$bundle")"
      echo '```'
      codesign -dvv "$bundle" 2>&1 | grep -E '^(Authority|TeamIdentifier|Identifier)=' || true
      codesign -d --entitlements - --xml "$bundle" 2>/dev/null | plutil -convert xml1 -o - - || true
      echo '```'
    done
  } | tee -a "$GITHUB_STEP_SUMMARY"
fi
