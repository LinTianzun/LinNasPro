@echo off
rem LinNasPro stop
chcp 936 >nul
taskkill /IM LinNasProPro-server.exe /F >nul 2>&1
if %errorlevel%==0 (
  echo [LinNasPro] 已停止。
) else (
  echo [LinNasPro] 服务未在运行。
)
ping -n 2 127.0.0.1 >nul
