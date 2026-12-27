@echo off
setlocal
powershell.exe -NoProfile -File "%~dp0Genie-Groq.ps1"
if errorlevel 1 pause
