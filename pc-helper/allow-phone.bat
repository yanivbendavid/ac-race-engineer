@echo off
rem Lets phones on the local network reach the helper through Windows Firewall.
title AC Race Engineer - allow phone
fltmc >nul 2>&1
if errorlevel 1 (
  set "SELF=%~f0"
  powershell -NoProfile -Command "Start-Process -FilePath $env:SELF -Verb RunAs"
  exit /b
)
set "PY=%~dp0python\python.exe"
if not exist "%PY%" (
  echo Unzip the whole folder first, then run this again.
  pause
  exit /b 1
)
rem An earlier "Cancel" in the firewall prompt leaves a rule that blocks the helper.
netsh advfirewall firewall delete rule name=all dir=in program="%PY%" >nul
netsh advfirewall firewall add rule name="AC Race Engineer" dir=in action=allow program="%PY%" protocol=TCP localport=9680 remoteip=localsubnet profile=any
if errorlevel 1 goto failed
netsh advfirewall firewall add rule name="AC Race Engineer" dir=in action=allow program="%PY%" protocol=UDP localport=9681 remoteip=localsubnet profile=any
if errorlevel 1 goto failed
echo Done. Start helper.bat, then search again on your phone.
pause
exit /b 0
:failed
echo Windows didn't accept the change. Another firewall or a work policy may control this PC.
pause
exit /b 1
