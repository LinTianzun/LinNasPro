@echo off
rem LinNasPro silent launcher (ASCII filename, safe for VBS autostart)
chcp 936 >nul
cd /d "%~dp0"
start "LinNasPro-server" /min "%~dp0LinNasProPro-server.exe" -no-browser
