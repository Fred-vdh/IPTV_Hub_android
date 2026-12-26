#!/usr/bin/env bash
set -euo pipefail

# Usage:
#   ./release.sh 1.0.2 "Description des nouveautés"
#
# Ce script :
#  1. Incrémente versionCode dans version.properties et met à jour versionName
#  2. Compile l'APK release signé avec app/release-keystore.jks
#  3. Copie l'APK vers IPTV_Hub_AndroidTV.apk (URL fixe Downloader/OTA)
#     et IPTV_Hub_AndroidTV_v<versionName>.apk
#  4. Met à jour version.json prêt à être téléversé sur GitHub Releases

NEW_VERSION="${1:-}"
CHANGELOG="${2:-Améliorations et corrections diverses.}"

if [ -z "$NEW_VERSION" ]; then
  echo "Usage: ./release.sh <nouvelle_version> [\"changelog\"]"
  echo "Exemple: ./release.sh 1.0.2 \"Corrections navigation télécommande\""
  exit 1
fi

export JAVA_HOME="${JAVA_HOME:-/home/fredvdh/tools/jdk-17.0.20.1+1}"
export PATH="$JAVA_HOME/bin:$PATH"

CURRENT_CODE=$(grep '^versionCode=' version.properties | cut -d'=' -f2)
UPDATE_URL=$(grep '^updateUrl=' version.properties | cut -d'=' -f2-)
NEXT_CODE=$((CURRENT_CODE + 1))

cat > version.properties <<EOF
versionCode=${NEXT_CODE}
versionName=${NEW_VERSION}
updateUrl=${UPDATE_URL}
EOF

echo "==> Version bumpée : v${NEW_VERSION} (versionCode=${NEXT_CODE})"

bash ./gradlew assembleRelease --no-watch-fs

cp app/build/outputs/apk/release/app-release.apk IPTV_Hub_AndroidTV.apk
cp app/build/outputs/apk/release/app-release.apk "IPTV_Hub_AndroidTV_v${NEW_VERSION}.apk"

APK_URL="${UPDATE_URL%version.json}IPTV_Hub_AndroidTV.apk"

cat > version.json <<EOF
{
  "versionCode": ${NEXT_CODE},
  "versionName": "${NEW_VERSION}",
  "apkUrl": "${APK_URL}",
  "changelog": "${CHANGELOG}",
  "minSdk": 21
}
EOF

echo "==> Prêt pour GitHub Releases :"
echo "    1. IPTV_Hub_AndroidTV.apk"
echo "    2. version.json"
echo "    (copie locale versionnée : IPTV_Hub_AndroidTV_v${NEW_VERSION}.apk)"
