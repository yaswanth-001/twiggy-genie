param([int]$Port=8080)
$ErrorActionPreference='SilentlyContinue'
try {
 $health=Invoke-RestMethod -Uri "http://127.0.0.1:$Port/api/health" -TimeoutSec 3
 if($health.service -eq 'twiggy-genie' -and $health.status -eq 'ready'){
  Write-Host "Twiggy is already running. Open http://localhost:$Port."
  exit 10
 }
}catch{}
$socket=[System.Net.Sockets.TcpClient]::new()
try{
 $task=$socket.ConnectAsync('127.0.0.1',$Port)
 if($task.Wait(1000) -and $socket.Connected){
  Write-Host "Port $Port is occupied or Twiggy is still starting. Wait for startup, or close the old server window before retrying."
  exit 11
 }
}catch{}finally{$socket.Dispose()}
exit 0
