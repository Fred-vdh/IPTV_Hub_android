@echo off
echo ======================================================================
echo       IPTV Hub TV - Compilation et Deploiement sur LDPlayer
echo ======================================================================
echo.

:: 1. Configuration de l'environnement Java (JDK 21 stable)
if exist "C:\Users\%USERNAME%\.jdks\jbr-21.0.11" (
    set "JAVA_HOME=C:\Users\%USERNAME%\.jdks\jbr-21.0.11"
) else if exist "C:\Program Files\Android\Android Studio\jbr" (
    set "JAVA_HOME=C:\Program Files\Android\Android Studio\jbr"
)
set "PATH=%JAVA_HOME%\bin;%PATH%"

:: 2. Localisation du binaire ADB (priorite LDPlayer 14)
set "ADB_BIN="
if exist "C:\LDPlayer\LDPlayer14\adb.exe" (
    set "ADB_BIN=C:\LDPlayer\LDPlayer14\adb.exe"
) else if exist "C:\Users\%USERNAME%\AppData\Local\Android\Sdk\platform-tools\adb.exe" (
    set "ADB_BIN=C:\Users\%USERNAME%\AppData\Local\Android\Sdk\platform-tools\adb.exe"
) else if exist "C:\LDPlayer\LDPlayer9\adb.exe" (
    set "ADB_BIN=C:\LDPlayer\LDPlayer9\adb.exe"
)

:: 3. Localisation de Gradle
set "GRADLE_BIN=%~dp0gradlew.bat"
if not exist "%GRADLE_BIN%" (
    set "GRADLE_BIN=C:\Users\%USERNAME%\.gradle\wrapper\dists\gradle-8.13-bin\5xuhj0ry160q40clulazy9h7d\gradle-8.13\bin\gradle.bat"
)

echo [*] Verification Java :
"%JAVA_HOME%\bin\java.exe" -version
echo.

echo [*] Lancement de la compilation Gradle Release (--no-watch-fs)...
call "%GRADLE_BIN%" assembleRelease --no-watch-fs

if %ERRORLEVEL% NEQ 0 (
    echo.
    echo [ERREUR] La compilation a echoue. Verifiez les logs ci-dessus.
    pause
    exit /b %ERRORLEVEL%
)

echo.
echo [SUCCES] Compilation terminee avec succes !
set "APK_SOURCE=app\build\outputs\apk\release\app-release.apk"
set "APK_ROOT=IPTV_Hub_AndroidTV_v1.0.0.apk"

if exist "%APK_SOURCE%" (
    copy /y "%APK_SOURCE%" "%APK_ROOT%" >nul
    echo [*] APK Release mis a jour a la racine : %APK_ROOT%
)

:: 4. Installation et lancement sur LDPlayer via ADB
if defined ADB_BIN (
    echo [*] Verification de la connexion avec l'instance LDPlayer 14...
    "%ADB_BIN%" devices
    echo.
    echo [*] Installation de IPTV Hub TV sur LDPlayer (emulator-5554)...
    "%ADB_BIN%" -s emulator-5554 install -r -d "%APK_ROOT%"
    if %ERRORLEVEL% NEQ 0 (
        "%ADB_BIN%" install -r -d "%APK_ROOT%"
    )
    if %ERRORLEVEL% EQU 0 (
        echo.
        echo [*] Lancement de l'application sur LDPlayer...
        "%ADB_BIN%" -s emulator-5554 shell am start -n com.iptvhub.tv/.ui.login.LoginActivity
        echo.
        echo [OK] IPTV Hub TV est lance sur votre ecran LDPlayer 14 !
    ) else (
        echo [ATTENTION] Impossible d'installer automatiquement via ADB.
    )
) else (
    echo [INFO] ADB non trouve automatiquement.
)

echo.
echo ======================================================================
echo Application prete !
echo ======================================================================
echo.
pause
exit /b 0
