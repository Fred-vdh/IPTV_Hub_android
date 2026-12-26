# Installation & Mise à jour — IPTV Hub Android TV

## Code Downloader (AFTVnews)

| Information | Valeur |
|---|---|
| **Code numérique Downloader** | `9503072` |
| **Lien court** | `aftv.news/9503072` |
| **URL permanente de l'APK** | `https://github.com/Fred-vdh/IPTV_Hub_android/releases/latest/download/IPTV_Hub_AndroidTV.apk` |
| **URL permanente `version.json` (OTA)** | `https://github.com/Fred-vdh/IPTV_Hub_android/releases/latest/download/version.json` |
| **Dépôt GitHub** | `https://github.com/Fred-vdh/IPTV_Hub_android` |

Ce code pointe **toujours** vers la dernière release publiée sur GitHub (il ne change pas lors des mises à jour).

## Publier une nouvelle version

1. Compiler et incrémenter automatiquement `versionCode` + mettre à jour `version.json` :
   ```bash
   ./release.sh 1.0.2 "Description des nouveautés"
   ```
2. Pousser les fichiers de version :
   ```bash
   git add version.properties version.json
   git commit -m "Release v1.0.2"
   git push
   ```
3. Créer la Release GitHub avec les 2 fichiers permanents :
   ```bash
   gh release create v1.0.2 IPTV_Hub_AndroidTV.apk version.json --title "IPTV Hub Android TV v1.0.2" --notes "Description des nouveautés"
   ```

## Signature de l'APK

La signature release fixe est stockée localement (non versionnée sur GitHub pour des raisons de sécurité) dans :
- `app/release-keystore.jks`
- `keystore.properties`

Conserver ces 2 fichiers en lieu sûr et les copier sur tout autre PC utilisé pour compiler l'application afin de garantir que les mises à jour s'installent toujours par-dessus la version existante sans erreur de conflit de signature.
