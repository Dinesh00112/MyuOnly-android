#!/bin/sh
# Publishes the version in app/build.gradle.kts: builds it here, where the signing key is, pushes main,
# and puts the app and version.json on the "releases" branch, which installed apps read.
#
#   ./publish.sh "What is new"              an update people may put off
#   ./publish.sh "What is new" --required   older versions must update before they can be used
set -eu
cd "$(dirname "$0")"
SIGNER=89adcc8ad54ffdc2288d034bd8a2ee1d8406367494473ada198b90b68b3876c5
notes=${1:?Say what is new, in quotes}
required=${2:-}
[ -z "$required" ] || [ "$required" = --required ] || { echo "Unknown option $required"; exit 1; }
[ "$(git branch --show-current)" = main ] || { echo "Switch to main first"; exit 1; }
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
json=$(OLD="$old" NOTES="$notes" REQUIRED="$required" python3 -I - "$code" "$name" "$apk" <<'PY'
import hashlib, json, os, sys
code, name, apk = int(sys.argv[1]), sys.argv[2], sys.argv[3]
old = json.loads(os.environ["OLD"] or "{}")
if code <= old.get("versionCode", 0):
    sys.exit("Raise versionCode in app/build.gradle.kts first: %d is already published" % old["versionCode"])
data = open(apk, "rb").read()
print(json.dumps({"versionCode": code, "versionName": name,
    "minVersionCode": code if os.environ["REQUIRED"] else old.get("minVersionCode", 0),
    "size": len(data), "sha256": hashlib.sha256(data).hexdigest(), "notes": os.environ["NOTES"]}))
PY
)

git push -q origin main
# The branch holds only the newest release, so the repository does not grow with every version.
app=$(git hash-object -w "$apk")
info=$(printf '%s\n' "$json" | git hash-object -w --stdin)
tree=$(printf '100644 blob %s\tMyuOnly-%s.apk\n100644 blob %s\tversion.json\n' "$app" "$name" "$info" | git mktree)
commit=$(git commit-tree "$tree" -m "Version $name")
git push -qf origin "$commit:refs/heads/releases"
echo "Published $name ($code)"
