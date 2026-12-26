@echo off
taskkill /F /IM java.exe 2>nul
taskkill /F /IM javaw.exe 2>nul
exit /b 0
