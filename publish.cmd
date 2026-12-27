@echo off
setlocal
powershell.exe -NoProfile -File "%~dp0publish.ps1"
if errorlevel 1 echo Publication stopped. See the message above.
pause
