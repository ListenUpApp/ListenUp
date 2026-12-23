#!/usr/bin/env bash
# Removes the `new` marker from every section of the record of what clients send.
#
# WHY THIS EXISTS. A section marked `new` may still grow, because no server that has it is out. The Release workflow
# runs this for every release, in the commit everything is built from, so what a released server has can't be added to:
# WhatClientsSendTest fails on it, and a branch that did so meanwhile conflicts with this change of the same line.
#
# Usage: close-released-features.sh [record]    A second run changes nothing.
set -euo pipefail
RECORD="${1:-contract/src/jvmTest/resources/what-clients-send.txt}"
test -s "$RECORD" || { echo "::error::$RECORD is missing or empty."; exit 1; }

sed -i -E 's/^(\[[A-Z0-9_]+\]) new( |$)/\1\2/' "$RECORD"

# A marker left behind, by a typo in its heading say, would let a released feature grow.
if grep -nE '^\[.*\].* new( |$)' "$RECORD"; then
  echo "::error::Those headings are still marked new."
  exit 1
fi
