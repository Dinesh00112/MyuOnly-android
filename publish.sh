#!/bin/sh
# Publishes the version in app/build.gradle.kts: builds it here, where the signing key is, pushes main,
# and puts the app and version.json on the "releases" branch, which installed apps read. From there GitHub
# adds it to the releases page, which keeps every version.
#
#   ./publish.sh "What is new"              an update people may put off
#   ./publish.sh "What is new" --required   older versions must update before they can be used
#   ./publish.sh "What is new" --check      builds and checks everything, and publishes nothing
#
# release/notes.json holds what the update offer shows: the new, changed and fixed lines, and up to four
# example screens (JPEG files beside it). It has to name the version being published.
#
# The workflow publish.yml runs this on GitHub, with the key from a repository secret.
set -eu
cd "$(dirname "$0")"
SIGNER=89adcc8ad54ffdc2288d034bd8a2ee1d8406367494473ada198b90b68b3876c5
notes=${1:?Say what is new, in quotes}
shift
required="" check=""
for option; do case $option in --required) required=$option;; --check) check=$option;; *) echo "Unknown option $option"; exit 1;; esac; done
[ -n "$check" ] || [ "$(git branch --show-current)" = main ] || { echo "Switch to main first"; exit 1; }
[ -z "$(git status --porcelain)" ] || { echo "Commit your changes first"; exit 1; }

export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
nice -n 10 ./gradlew -q --no-daemon --max-workers=2 assembleRelease
apk=app/build/outputs/apk/release/app-release.apk
signer=$(ls "$ANDROID_HOME"/build-tools/*/apksigner "$ANDROID_HOME"/build-tools/*/apksigner.bat 2>/dev/null | sort -V | tail -1) # .bat on Windows
"$signer" verify --print-certs "$apk" | grep -q "$SIGNER" || { echo "Signed with another key: installed apps would refuse it"; exit 1; }

code=$(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' app/build.gradle.kts)
name=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
grep -q "Version($code, \"$name\"" app/src/main/java/local/musicplayer/News.kt || { echo "Say what is new in $name in News.kt first"; exit 1; }
old=""
if git fetch -q origin releases 2>/dev/null; then old=$(git show FETCH_HEAD:version.json); fi
page=https://github.com/Dinesh00112/Oryth-android/releases
curl -sfIL -o /dev/null "$page" || { echo "$page does not open. Rename the repository to match it first, or this version could never find updates"; exit 1; }
kept() { curl -sfIL -o /dev/null "$page/download/v$1/Oryth-$1.apk" || curl -sfIL -o /dev/null "$page/download/v$1/MyuOnly-$1.apk"; } # the name until 1.25
# The branch is about to be replaced, so the version on it has to be on the releases page already.
last=$(printf '%s' "$old" | sed -n 's/.*"versionName": "\([^"]*\)".*/\1/p')
[ -z "$last" ] || kept "$last" || { echo "Version $last is not on $page yet. Look at the Release job under Actions first"; exit 1; }
json=$(OLD="$old" NOTES="$notes" REQUIRED="$required" python3 -I - "$code" "$name" "$apk" <<'PY'
import hashlib, json, os, sys
code, name, apk = int(sys.argv[1]), sys.argv[2], sys.argv[3]
old = json.loads(os.environ["OLD"] or "{}")
if code <= old.get("versionCode", 0):
    sys.exit("Raise versionCode in app/build.gradle.kts first: %d is already published" % old["versionCode"])
data = open(apk, "rb").read()
told = json.load(open("release/notes.json", encoding="utf-8"))
if told.get("version") != name:
    sys.exit("Say what is new, changed and fixed in %s in release/notes.json first" % name)
screens = told.get("screenshots", [])
if len(screens) > 4:
    sys.exit("At most four screenshots")
for one in screens:
    if not 0 < os.path.getsize("release/" + one["file"]) <= 600000:
        sys.exit("%s must be a JPEG of at most 600 KB" % one["file"])
print(json.dumps({
    "changes": {key: told.get(key, []) for key in ("new", "changed", "fixed")},
    "shots": [{"file": "shot-%s-%d.jpg" % (name, i + 1), "words": one.get("words", "")} for i, one in enumerate(screens)],"versionCode": code, "versionName": name,
    "minVersionCode": code if os.environ["REQUIRED"] else old.get("minVersionCode", 0),
    "size": len(data), "sha256": hashlib.sha256(data).hexdigest(), "notes": os.environ["NOTES"]}))
PY
)

echo "$json"
[ -z "$check" ] || { echo "Version $name ($code) is fine. Nothing was published"; exit 0; }

git push -q origin main
git tag -f "v$name" > /dev/null
git push -q origin "v$name"
# Versions up to 1.25 ask for the update by the app's old name, MyuOnly, so the same file is there under both names.
# The branch holds only the newest release, so the repository does not grow with every version. The releases page keeps them all.
app=$(git hash-object -w "$apk")
if [ "${GITHUB_ACTIONS:-}" = true ]; then
    # What a workflow pushes starts no other workflow, and it may not push workflow files. So the releases page comes first, from here, and .github stays out.
    cp "$apk" "Oryth-$name.apk"
    printf '%s\n' "$notes" > notes.md
    gh release view "v$name" > /dev/null 2>&1 || gh release create "v$name" "Oryth-$name.apk" --verify-tag --latest --title "Oryth $name" --notes-file notes.md
    github=""
else
    job=$(git rev-parse HEAD:.github/workflows/release.yml)
    flows=$(printf '100644 blob %s\trelease.yml\n' "$job" | git mktree)
    github=$(printf '040000 tree %s\tworkflows\n' "$flows" | git mktree)
fi
info=$(printf '%s\n' "$json" | git hash-object -w --stdin)
shots=$(python3 -I - "$name" <<'PY'
import json, subprocess, sys
for i, one in enumerate(json.load(open("release/notes.json", encoding="utf-8")).get("screenshots", [])):
    blob = subprocess.run(["git", "hash-object", "-w", "release/" + one["file"]], capture_output=True, text=True, check=True).stdout.strip()
    print("100644 blob %s\tshot-%s-%d.jpg" % (blob, sys.argv[1], i + 1))
PY
)
tree=$({ [ -z "$github" ] || printf '040000 tree %s\t.github\n' "$github"
    [ -z "$shots" ] || printf '%s\n' "$shots"
    printf '100644 blob %s\tMyuOnly-%s.apk\n100644 blob %s\tOryth-%s.apk\n100644 blob %s\tversion.json\n' "$app" "$name" "$app" "$name" "$info"; } | git mktree)
commit=$(git commit-tree "$tree" -m "Version $name")
git push -qf origin "$commit:refs/heads/releases"
echo "Published $name ($code)"
for i in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18; do kept "$name" && { echo "It is on $page too"; exit 0; }; sleep 10; done
echo "It is not on $page yet. Look at the Release job under Actions"; exit 1
