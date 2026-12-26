# IPTV Hub TV - Application Android TV pour LDPlayer

Application IPTV complète pour **Android TV** et l'émulateur **LDPlayer**, conçue pour être **pilotée à 100% à la télécommande** (sans souris) et compatible avec l'application `TelecommandeADB`.

---

## 📥 Installation (Downloader) & Mise à jour automatique

- **Code Downloader** : `9503072`
- **Lien court** : `aftv.news/9503072`
- **URL permanente APK** : `https://github.com/Fred-vdh/IPTV_Hub_android/releases/latest/download/IPTV_Hub_AndroidTV.apk`
- **URL permanente OTA (`version.json`)** : `https://github.com/Fred-vdh/IPTV_Hub_android/releases/latest/download/version.json`

Voir [`DOWNLOADER.md`](DOWNLOADER.md) pour la procédure de publication d'une nouvelle release et les informations de signature.

---

## 📺 Fonctionnalités Xtream Codes & TV

- **Authentification Xtream Codes Complète** : Connexion par URL serveur, identifiant et mot de passe avec mémorisation automatique et reprise de session.
- **Affichage des Informations du Compte** : Statut du compte (Actif/Inactif), date d'expiration de l'abonnement et heure en temps réel.
- **En Direct (Live TV)** :
  - Catégorisation complète (France Généraliste, Sport, Cinéma, etc.).
  - Logos de chaînes haute définition mis en cache avec Glide.
  - Recherche en direct par mot-clé au clavier LDPlayer ou virtuel.
  - Gestion des Favoris (étoile jaune et catégorie dédiée).
- **Films (VOD)** :
  - Grille d'affiches 4 colonnes haute résolution avec notes IMDb / Xtream et années.
  - Fiche détaillée complète (Synopsis, Casting, Réalisateur, Durée, Genre).
  - Lancement immédiat en plein écran.
- **Séries TV** :
  - Catalogue par catégories.
  - Fiche série avec arborescence des Saisons et liste des Épisodes avec durée et titre.
  - Lecture directe de n'importe quel épisode en un clic.
- **Lecteur Vidéo Haute Performance (Media3 / ExoPlayer)** :
  - Décodage fluide des flux HLS (`.m3u8`), MPEG-TS (`.ts`), MP4 et MKV.
  - **OSD escamotable** : S'affiche sur action télécommande et s'efface automatiquement après 5 secondes.
  - **Zapping direct au D-Pad** : Touches `Haut` / `Bas` pour changer instantanément de chaîne sans quitter le plein écran.
  - **Volet rapide des chaînes (Overlay)** : Touche `Gauche` pour faire défiler la liste des chaînes par transparence latérale sans interrompre la vidéo en cours.

---

## 🎮 Contrôles à la Télécommande (LDPlayer / TelecommandeADB)

L'interface est calibrée pour répondre aux touches standard ADB de votre télécommande virtuelle :

| Touche Télécommande | Action dans l'application |
|---|---|
| **D-Pad Haut / Bas** | Déplacement vertical dans les listes / **Zapping chaîne suivante / précédente** en lecture |
| **D-Pad Gauche** | Retour à la colonne catégories / **Ouvrir le panneau transparent des chaînes** en lecture |
| **D-Pad Droite** | Passage de la sidebar aux chaînes / Fermer le panneau latéral |
| **Bouton OK / Select** | Valider la sélection / Lancer un flux / **Afficher le menu OSD** en cours de lecture |
| **Bouton Retour (Back)** | Fermer l'overlay / Masquer l'OSD / Revenir à l'écran précédent |
| **Lecture / Pause** | Mettre en pause ou reprendre la vidéo |
| **Chaine + / -** | Zapper vers la chaîne suivante / précédente |

---

## 🚀 Compilation et Installation sur LDPlayer

### Option 1 : Déploiement Automatique en 1 clic
Double-cliquez simplement sur :
```powershell
deploy_to_ldplayer.bat
```
Ce script :
1. Configure automatiquement l'environnement Java moderne (JBR Android Studio).
2. Compile l'APK en mode Debug avec Gradle.
3. Détecte votre instance LDPlayer ouverte et installe l'APK directement.
4. Lance l'application `IPTV Hub TV` sur LDPlayer.

### Option 2 : Glisser-Déposer manuel
Si LDPlayer n'a pas ADB ouvert sur le port par défaut, vous pouvez simplement compiler ou récupérer l'APK généré sous :
```
app\build\outputs\apk\debug\app-debug.apk
```
Et le faire **glisser-déposer** avec la souris dans la fenêtre de LDPlayer pour l'installer.

### Télécommande
Pour piloter l'application, lancez :
```powershell
run_telecommande.bat
```
Ou lancez directement `python main.py` dans `E:\prog-ia\TelecommandeADB`.
