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
rem Remove our own earlier rules, so running this twice doesn't add them twice.
for %%N in ("AC Race Engineer" "AC Race Engineer (app)" "AC Race Engineer (search)") do netsh advfirewall firewall delete rule name=%%N >nul
rem Choosing "Cancel" in the Windows prompt leaves a rule that blocks the helper, and a block beats an allow.
netsh advfirewall firewall delete rule name=all dir=in program="%PY%" >nul
rem The same for a helper that is running from another folder.
powershell -NoProfile -Command "$c = Get-NetTCPConnection -LocalPort 9680 -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1; if ($c) { $exe = (Get-Process -Id $c.OwningProcess).Path; if ($exe -like '*\python\python.exe') { Get-NetFirewallApplicationFilter -Program $exe -ErrorAction SilentlyContinue | Get-NetFirewallRule | Where-Object { $_.Direction -eq 'Inbound' -and $_.Action -eq 'Block' } | Remove-NetFirewallRule } }"
rem Only these two ports, and only from the local network.
netsh advfirewall firewall add rule name="AC Race Engineer (app)" dir=in action=allow protocol=TCP localport=9680 remoteip=localsubnet profile=any >nul
if errorlevel 1 goto failed
netsh advfirewall firewall add rule name="AC Race Engineer (search)" dir=in action=allow protocol=UDP localport=9681 remoteip=localsubnet profile=any >nul
if errorlevel 1 goto failed
echo Done. Start helper.bat if it isn't open, then search again on your phone.
powershell -NoProfile -Command "if (Get-NetFirewallProfile -PolicyStore ActiveStore | Where-Object { $_.Enabled -eq 'True' -and $_.AllowInboundRules -eq 'False' }) { exit 7 }"
if errorlevel 7 if not errorlevel 8 (
  echo.
  echo Windows is set to block all incoming connections, so your phone may still be blocked.
  echo Open Windows Security, then Firewall and network protection. Choose the network marked
  echo active, and untick the box that blocks all incoming connections.
)
echo.
echo Still blocked? Another firewall, such as Norton or McAfee, needs this program allowed:
echo   "%PY%"
pause
exit /b 0
:failed
echo Windows didn't accept the change. Another firewall or a work policy may control this PC.
pause
exit /b 1
