param([switch]$CheckOnly)
$ErrorActionPreference='Stop'
Set-Location -LiteralPath $PSScriptRoot
$expected='https://github.com/yaswanth-001/twiggy-genie.git'
$allow=@('.gitignore','.dockerignore','.github','Dockerfile','render.yaml','README.md','ARCHITECTURE.md','build.cjs','package.json','pom.xml','scripts','src','web','run.cmd','install-on-D.cmd','publish.cmd','publish.ps1','Genie-Groq.cmd','Genie-Groq.ps1','Genie-Groq-120B.cmd')
if($CheckOnly){Write-Host 'Ready for public source publication; no credentials are read.';return}
if((git rev-parse --is-inside-work-tree) -ne 'true'){throw 'Expected the original Git repository.'}
if((git branch --show-current) -ne 'main'){throw 'Expected the main branch. Review the current branch before publishing.'}
git add -- $allow
if($LASTEXITCODE -ne 0){throw 'Unable to stage project.'}
$bad=git ls-files | Where-Object {$_ -match '(^|/)(data|runtime|target|node_modules|\.codex|\.agents|\.env[^/]*)(/|$)|\.(db|mv\.db|zip|jar|class|dpapi|pem|key)$|desktop\.ini$'}
if($bad){throw 'Private, generated or workstation files are tracked. Review Git before publishing.'}
git grep --cached -I -q -E 'gsk_[A-Za-z0-9_-]{20,}|sk-[A-Za-z0-9_-]{25,}|-----BEGIN (RSA |EC |OPENSSH )?PRIVATE KEY-----'
if($LASTEXITCODE -eq 0){throw 'A potential secret was found in the staged source; publication stopped.'}
if($LASTEXITCODE -gt 1){throw 'Secret scan was unable to finish.'}
git diff --cached --quiet
if($LASTEXITCODE -eq 1){git commit -m "Prepare Twiggy Genie for public evaluation and deployment";if($LASTEXITCODE -ne 0){throw 'Commit failed. Check Git identity or permissions.'}}
elseif($LASTEXITCODE -ne 0){throw 'Git staging check failed.'}
$origin=git remote get-url origin 2>$null
if($LASTEXITCODE -ne 0){git remote add origin $expected;if($LASTEXITCODE -ne 0){throw 'Could not add GitHub remote.'}}
elseif($origin -ne $expected -and $origin -ne $expected.Substring(0,$expected.Length-4)){throw 'Existing origin does not match the requested repository.'}
$heads=git ls-remote --heads origin
if($LASTEXITCODE -ne 0){throw 'Create the public twiggy-genie repository on GitHub and sign into Git if requested.'}
if($heads){
 git fetch origin main
 if($LASTEXITCODE -ne 0){throw 'Expected a remote main branch.'}
 git merge-base --is-ancestor origin/main HEAD
 if($LASTEXITCODE -ne 0){
  $remoteFiles=@(git ls-tree -r --name-only origin/main)
  if($remoteFiles.Count -eq 1 -and $remoteFiles[0] -eq 'README.md'){
   git merge -s ours --allow-unrelated-histories --no-edit origin/main
   if($LASTEXITCODE -ne 0){throw 'Could not link initial GitHub README history.'}
  }else{throw 'Remote contains independent source. Review it before merging; nothing was overwritten.'}
 }
}
Write-Host "Public destination: $expected"
Write-Host 'Only reviewed source is staged. No local database or Groq credential.'
if((Read-Host 'Type PUBLISH to push your project') -cne 'PUBLISH'){Write-Host 'Publication cancelled.';return}
git push -u origin main
if($LASTEXITCODE -ne 0){throw 'GitHub push failed. Check authentication and repository permissions.'}
Write-Host 'Published. Verify the repository is Public in GitHub settings.' -ForegroundColor Green
