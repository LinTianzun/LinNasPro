@echo off
rem LinNasPro remove autostart
chcp 936 >nul
title LinNasPro remove autostart
set "VBS=%APPDATA%\Microsoft\Windows\Start Menu\Programs\Startup\linNasPro-autostart.vbs"
set "LEGACY_VBS=%APPDATA%\Microsoft\Windows\Start Menu\Programs\Startup\linNas-autostart.vbs"
if exist "%VBS%" (
  del "%VBS%"
  echo [LinNasPro] Autostart removed.
) else (
  echo [LinNasPro] Autostart was not installed.
)
if exist "%LEGACY_VBS%" (
  del "%LEGACY_VBS%"
  echo [linNas] Legacy autostart removed.
)
pause
