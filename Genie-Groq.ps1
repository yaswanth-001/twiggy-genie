param([switch]$CheckOnly,[switch]$ResetKey,[ValidateSet("openai/gpt-oss-20b","openai/gpt-oss-120b")][string]$Model="openai/gpt-oss-20b")
$ErrorActionPreference='Stop'
Set-Location -LiteralPath 'D:\twiggy-genie'
$java='C:\Program Files\Java\jdk-21\bin\java.exe'
foreach($file in @($java,'runtime\genie.jar','data\twiggy_genie_v1\restaurants.json')){
 if(!(Test-Path -LiteralPath $file)){throw "Missing file: $file"}
}
$env:GENIE_URL='https://api.groq.com/openai/v1/chat/completions'
$env:GENIE_MODEL=$Model
if($CheckOnly){Write-Host 'Groq launcher paths verified.';return}
Write-Host 'Twiggy Genie - Groq mode. Food requests can be sent to Groq. Use test data only.'
Write-Host 'Close the previous Genie server before continuing.'
$keyDir=Join-Path $env:LOCALAPPDATA 'TwiggyGenie'
$keyFile=Join-Path $keyDir 'groq-key.dpapi'
$secret=$null
try{
 if(!$ResetKey -and (Test-Path -LiteralPath $keyFile)){
   try{$secret=(Get-Content -LiteralPath $keyFile -Raw).Trim() | ConvertTo-SecureString}catch{Write-Host 'Saved credential cannot be decrypted. Enter it again.'}
 }
 if($null -eq $secret){
   $secret=Read-Host 'Paste your Groq API key once (hidden)' -AsSecureString
   $env:GENIE_API_KEY=[Net.NetworkCredential]::new('',$secret).Password.Trim()
   if(!$env:GENIE_API_KEY.StartsWith('gsk_')){throw 'Expected a Groq API key.'}
   New-Item -ItemType Directory -Path $keyDir -Force | Out-Null
   $secret | ConvertFrom-SecureString | Set-Content -LiteralPath $keyFile -Encoding ascii
   Write-Host 'Key encrypted for this Windows account. It is not stored in the project.'
 }else{
   $env:GENIE_API_KEY=[Net.NetworkCredential]::new('',$secret).Password.Trim()
   if(!$env:GENIE_API_KEY.StartsWith('gsk_')){throw 'Saved credential invalid; relaunch with -ResetKey.'}
   Write-Host 'Using your saved Windows-encrypted Groq credential.'
 }
 Write-Host 'Open http://127.0.0.1:8080 when Spring finishes starting. Keep this window open.'
 & powershell.exe -NoProfile -File (Join-Path $PSScriptRoot 'scripts\start-check.ps1')
if($LASTEXITCODE -eq 10){Start-Process 'http://localhost:8080';exit 0}
if($LASTEXITCODE -ne 0){throw 'Stop the old server or wait for it to finish starting.'}
Write-Host 'Keep this window open while using Twiggy Genie.'
& $java -jar runtime\genie.jar --server.address=127.0.0.1 --server.port=8080
 exit $LASTEXITCODE
}finally{
 $env:GENIE_API_KEY=$null
 if($null -ne $secret){$secret.Dispose()}
}
