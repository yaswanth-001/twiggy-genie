@echo off
setlocal
cd /d "%~dp0"
if /i "%~1"=="--local" goto local
if exist "%LOCALAPPDATA%\TwiggyGenie\groq-key.dpapi" (
 call Genie-Groq.cmd
 exit /b
)
:local
if exist "%ProgramFiles%\Java\jdk-21\bin\java.exe" set "JAVA_HOME=%ProgramFiles%\Java\jdk-21"
if defined JAVA_HOME set "PATH=%JAVA_HOME%\bin;%PATH%"
if not exist data\twiggy_genie_v1\intents.json node scripts\seed.mjs
if not exist data\twiggy_genie_v1\intents.json goto failed
powershell.exe -NoProfile -File "%~dp0scripts\start-check.ps1"
if errorlevel 11 goto occupied
if errorlevel 10 goto running
echo Open http://localhost:8080 after Spring finishes starting.
echo Keep this server window open while using Twiggy Genie.
if exist runtime\genie.jar (
 java -jar runtime\genie.jar
) else (
 call npm install || goto failed
 call npm run build || goto failed
 call mvn spring-boot:run
)
if errorlevel 1 goto failed
exit /b
:occupied
pause
exit /b 1
:running
start "" "http://localhost:8080"
exit /b 0
:failed
echo Startup failed. Check the prerequisites in README.md.
pause
exit /b 1
