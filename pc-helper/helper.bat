@echo off
title AC Race Engineer
if not "%~1"=="" goto window
if not exist "%~dp0python\pythonw.exe" (
  echo Unzip the whole folder first, then run this again.
  pause
  exit /b 1
)
start "" "%~dp0python\pythonw.exe" -m acre start
exit /b
:window
"%~dp0python\python.exe" -m acre %*
echo.
pause
