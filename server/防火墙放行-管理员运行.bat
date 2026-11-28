@echo off
rem 以管理员身份运行本脚本,开放 LinNasPro 端口(默认 52780)给局域网访问
title LinNasPro 防火墙放行
net session >nul 2>&1
if %errorlevel% neq 0 (
    echo 需要管理员权限,请右键选择"以管理员身份运行"
    pause
    exit /b 1
)
netsh advfirewall firewall delete rule name="LinNasPro" >nul 2>&1
rem 注意:不要在这里删除名为 linNas / LinNAS 的规则 —— netsh 的规则名不区分大小写,
rem 会误删上游 LinNAS 项目的防火墙规则,违反共存约束(docs/COEXISTENCE.md C4)。
netsh advfirewall firewall add rule name="LinNasPro" dir=in action=allow protocol=TCP localport=52780
echo.
echo 已放行 TCP 52780 端口(仅当前网络)
pause
