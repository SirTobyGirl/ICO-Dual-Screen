#!/usr/bin/env bash
# Publishes a built APK as a GitHub release for the in-app updater. ONLY WITH THE USER'S YES.
#
#   thor/release-apk.sh APK NOTES.txt
#
# NOTES.txt: what is new for players, a few short lines beginning with "- ". The tag is thor-build-<versionCode>, read from the APK.
# The commit must be on GitHub. Sign every release with the same key: Android refuses an update signed with another.
set -euo pipefail
apk="$(realpath "${1:?APK}")"; notes="$(realpath "${2:?NOTES.txt}")"
cd "$(dirname "${BASH_SOURCE[0]}")/.."
aapt="$(ls -d "${ANDROID_HOME:-$HOME/android/sdk}"/build-tools/*/aapt2 | tail -1)"
badging="$("$aapt" dump badging "$apk")"
build="$(sed -n "s/^package:.* versionCode='\([0-9]*\)'.*/\1/p" <<<"$badging")"
grep -q "^package: name='io.github.sirtobygirl.ico'" <<<"$badging" || { echo "this is another app's APK" >&2; exit 1; }
! grep -q '^application-debuggable' <<<"$badging" || { echo "a debug build is not for players" >&2; exit 1; }
[ -z "$(git status --porcelain --untracked-files=no)" ] || { echo "commit your changes first" >&2; exit 1; }
git fetch --quiet origin
git merge-base --is-ancestor HEAD "origin/$(git branch --show-current)" || { echo "this commit is not on GitHub yet" >&2; exit 1; }
# Always our own repository: with an upstream remote, gh would pick that one.
repo="$(git remote get-url origin | sed -E 's#(git@github.com:|https://github.com/)##; s#\.git$##')"
text="$(mktemp)"; trap 'rm -f "$text"' EXIT
{ echo "Install the APK, or update from the question the app asks at start. No game data is inside: it needs your own disc."; echo; echo "What's new:"; cat "$notes"; } > "$text"
# The tag goes up with git: creating it through the API wants the token's "workflow" scope where the tree has workflows.
git tag "thor-build-$build" HEAD
git push origin "refs/tags/thor-build-$build"
gh release create -R "$repo" "thor-build-$build" "$apk" --verify-tag --title "Thor build $build" --notes-file "$text"
