@echo off
setlocal
cd /d "%~dp0"
if exist "D:\twiggy-genie" (
 echo The destination already exists. No files changed.
 pause
 exit /b 1
)
robocopy "." "D:\twiggy-genie" /E /XD .git node_modules target /XF *.db *.log .env* /R:1 /W:1
if errorlevel 8 (
 echo Copy failed. Check access to drive D.
 pause
 exit /b 1
)
cd /d "D:\twiggy-genie"
git init -b main
call run.cmd
