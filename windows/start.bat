@echo off
if /i "%~1"=="--upgrade" goto :upgrade_bootstrap
chcp 936 >nul 2>&1
setlocal DisableDelayedExpansion
cd /d "%~dp0"
title LanCmd 启动器
set "PIDFILE=%APPDATA%\LanCmd\agent.pid"
set "LAUNCHLOG=%APPDATA%\LanCmd\launcher.log"

echo.
echo   LanCmd 局域网命令接收端
echo   ============================
echo.

if not exist "LanCmdAgent.exe" goto :noagent
if not exist "python\pythonw.exe" goto :nopy
if not exist "lan_command_agent.py" goto :noscript

if exist "%PIDFILE%" (
    call :running
    if not errorlevel 1 goto :already
)

echo   正在启动接收端...
start "" "LanCmdAgent.exe"

set /a WAITED=0
:poll
timeout /t 1 >nul
set /a WAITED+=1
if exist "%PIDFILE%" (
    call :running
    if not errorlevel 1 goto :ok
)
if %WAITED% lss 12 goto :poll

echo   [!] 等待 12 秒仍未检测到接收端。
echo.
if exist "%LAUNCHLOG%" (
    echo   ---- 启动日志 ----
    powershell -NoProfile -Command "Get-Content -LiteralPath $env:LAUNCHLOG -Tail 20 -Encoding UTF8" 2>nul
    echo   ------------------
    echo.
)
echo   请双击 诊断.bat 逐项检查。
goto :end

:already
call :adguard_companion
echo   接收端已经在运行
echo   手机打开 LanCmd App 就能连上。
goto :end

:ok
call :adguard_companion
echo   [OK] 已在后台运行
echo.
echo   没有窗口是正常的，接收端就是静默运行。
echo.
echo   接下来：
echo     1. 手机连同一个网络（同一 Wi-Fi、电脑开的热点都行）
echo     2. 打开 LanCmd App，会自动发现这台电脑
echo     3. 首次登记或更换凭据时，请在电脑核对手机编号并确认配对
echo.
echo   查看状态 / 停止 / 开机自启：双击 Start.exe
goto :end

:noagent
echo   [X] 找不到 LanCmdAgent.exe
echo       请完整解压整个文件夹。
goto :end

:nopy
echo   [X] 找不到 python\pythonw.exe
echo       解压不完整，或被安全软件隔离。
echo       请检查安装包来源和文件完整性。
goto :end

:noscript
echo   [X] 找不到 lan_command_agent.py
echo       请完整解压整个文件夹。
goto :end

:end
echo.
pause
endlocal
exit /b 0

:running
if exist "LanCmdCtl.exe" (
    "LanCmdCtl.exe" --status >nul 2>&1
    if errorlevel 1 exit /b 1
    exit /b 0
)
rem Older packages without the controller only provide a PID marker.
if exist "%PIDFILE%" exit /b 0
exit /b 1

:adguard_companion
setlocal DisableDelayedExpansion
if not exist "%~dp0adguard_service.py" goto :adguard_companion_done
if not exist "%~dp0python\python.exe" goto :adguard_companion_done
if not defined APPDATA goto :adguard_companion_done
if not exist "%APPDATA%\LanCmd" mkdir "%APPDATA%\LanCmd" >nul 2>&1
"%~dp0python\python.exe" -I -X utf8 -B "%~dp0adguard_service.py" --start-if-enabled >>"%APPDATA%\LanCmd\adguard-service.log" 2>&1
:adguard_companion_done
endlocal
exit /b 0

:upgrade_bootstrap
rem LANCMD_UPGRADE_BOOTSTRAP_V1 - no pause, no GUI launcher, cmd /c exits.
setlocal DisableDelayedExpansion
cd /d "%~dp0"
if not defined LANCMD_UPGRADE_STARTED exit /b 2
if not exist "python\pythonw.exe" exit /b 3
"python\pythonw.exe" -B "local_upgrade.py" --launch-receiver
set "ADGUARD_RECEIVER_EXIT=%errorlevel%"
call :adguard_companion
exit /b %ADGUARD_RECEIVER_EXIT%
