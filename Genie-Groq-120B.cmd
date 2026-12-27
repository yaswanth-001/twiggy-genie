@echo off
cd /d "%~dp0"
powershell.exe -NoProfile -File "%~dp0Genie-Groq.ps1" -Model "openai/gpt-oss-120b"
pause
