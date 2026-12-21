@echo off
setlocal
cd /d "%~dp0"
where gh >nul 2>nul
if errorlevel 1 (
 echo GitHub CLI is required. Install it from https://cli.github.com/ then run gh auth login.
 pause
 exit /b 1
)
gh auth status || goto failed
if not exist .git git init -b main
git add -- .gitignore .dockerignore .github Dockerfile README.md ARCHITECTURE.md build.cjs package.json pom.xml scripts src web run.cmd install-on-D.cmd publish.cmd || goto failed
git diff --cached --quiet || git commit -m "Implement Twiggy Genie ordering and contract tests" || goto failed
git ls-files | findstr /B /I /C:"data/" /C:"runtime/" /C:".env" /C:"target/" >nul && goto failed
git status --short
echo This will publish the local commit history to a new PUBLIC repository named twiggy-genie.
choice /C YN /M "Publish now"
if errorlevel 2 exit /b 0
gh repo create twiggy-genie --public --source=. --remote=origin --push || goto failed
gh repo view --web
exit /b
:failed
echo Check the Git and GitHub CLI messages above.
pause
exit /b 1
