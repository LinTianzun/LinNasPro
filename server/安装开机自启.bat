@echo off
rem LinNasPro install autostart
chcp 936 >nul
title LinNasPro install autostart
set "STARTUP=%APPDATA%\Microsoft\Windows\Start Menu\Programs\Startup"

if not exist "%STARTUP%" (
  echo [LinNasPro] Startup folder not found: %STARTUP%
  pause
  exit /b 1
)

if not exist "%~dp0start-LinNasProPro.bat" (
  echo [LinNasPro] start-LinNasProPro.bat not found next to this script.
  pause
  exit /b 1
)

rem VBS launcher: runs the server silently at logon (no console window)
set "VBS=%STARTUP%\LinNasProPro-autostart.vbs"
> "%VBS%" echo Set sh = CreateObject("WScript.Shell")
>> "%VBS%" echo sh.Run """%~dp0start-LinNasProPro.bat""", 0, False

echo [LinNasPro] Autostart installed:
echo    %VBS%
echo.
echo LinNasPro will start automatically when you log in.
echo To remove it, run Ð¶ÔØ¿ª»ú×ÔÆô.bat
pause
