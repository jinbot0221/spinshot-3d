# SpinShot3D: read Quick Tunnel URL from Docker logs, without showing secrets.
# This PowerShell script works with Windows PowerShell 5.1 (preinstalled on Windows 11).
param(
  [Parameter(Mandatory=$true)][string] $ServerDir,
  [string] $SaveFile = ""
)
$ErrorActionPreference = 'Stop'
if (-not (Test-Path (Join-Path $ServerDir 'compose.quick-tunnel.yaml'))) {
  Write-Host '[ERROR] Missing compose.quick-tunnel.yaml.'
  exit 2
}
Push-Location $ServerDir
try {
  $url = $null
  # cloudflared may take a few seconds to connect and print the random domain.
  for ($attempt = 1; $attempt -le 10; $attempt++) {
    $raw = (& docker compose --env-file .env -f compose.yaml -f compose.quick-tunnel.yaml logs --no-color --no-log-prefix --tail 160 cloudflared 2>&1 | Out-String)
    if ($LASTEXITCODE -ne 0) { throw 'docker compose logs failed.' }
    $hits = [regex]::Matches($raw, 'https://[a-zA-Z0-9-]+\.trycloudflare\.com', 'IgnoreCase')
    if ($hits.Count -gt 0) {
      $url = $hits[$hits.Count - 1].Value.TrimEnd('/')
      break
    }
    Start-Sleep -Milliseconds 850
  }
  if (-not $url) {
    Write-Host '[NOT READY] Quick Tunnel URL not found in recent logs.'
    Write-Host 'Run CHECK_QUICK.bat or: docker compose -f compose.yaml -f compose.quick-tunnel.yaml logs cloudflared'
    exit 1
  }
  Write-Host ''
  Write-Host '--------------------------------------------------------'
  Write-Host 'ANDROID SERVER HTTPS URL (copy the whole URL):'
  Write-Host $url
  Write-Host '--------------------------------------------------------'
  Write-Host 'Open this URL + /health in Chrome using CELLULAR DATA.'
  Write-Host 'If tunnel restarts, URL changes. Reenter new URL in APK.'
  if ($SaveFile) {
    $parent = Split-Path $SaveFile -Parent
    if (-not (Test-Path $parent)) { New-Item -ItemType Directory -Path $parent -Force | Out-Null }
    Set-Content -LiteralPath $SaveFile -Value $url -Encoding ASCII
    Write-Host ('Local URL file saved: ' + $SaveFile)
  }
  exit 0
} catch {
  Write-Host ('[ERROR] ' + $_.Exception.Message)
  exit 2
} finally {
  Pop-Location
}
