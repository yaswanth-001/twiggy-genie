@echo off
setlocal
cd /d "%~dp0"
if exist "%ProgramFiles%\Java\jdk-21\bin\java.exe" set "JAVA_HOME=%ProgramFiles%\Java\jdk-21"
if defined JAVA_HOME set "PATH=%JAVA_HOME%\bin;%PATH%"
if not exist data\twiggy_genie_v1\intents.json node scripts\seed.mjs
if not exist data\twiggy_genie_v1\intents.json goto failed
echo Open http://localhost:8080 after Spring finishes starting.
if exist runtime\genie.jar (
 java -jar runtime\genie.jar
) else (
 call npm install || goto failed
 call npm run build || goto failed
 call mvn spring-boot:run
)
if errorlevel 1 goto failed
exit /b
:failed
echo Startup failed. Check the prerequisites in README.md.
pause
exit /b 1
