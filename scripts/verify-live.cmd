@echo off
setlocal
cd /d "%~dp0.."
if not defined BASE_URL set "BASE_URL=http://localhost:8080"
echo Testing the running Twiggy Genie instance at %BASE_URL%
echo This creates an evaluation account and a simulated order.
call npm install --no-save --no-audit --no-fund @modelcontextprotocol/sdk@1 || goto failed
node scripts\mcp-smoke.mjs || goto failed
echo Live SDK verification passed.
pause
exit /b 0
:failed
echo Live verification did not complete. Check the server URL, Node.js and internet access.
pause
exit /b 1
