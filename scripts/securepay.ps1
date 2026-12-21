<#
  SecurePay Core launcher (Windows PowerShell 5.1+). Called by build-and-run.bat, stop-all.bat,
  rebuild.bat and reset-environment.bat.   Usage: securepay.ps1 up | stop | rebuild | reset [-Force]
#>
param(
    [Parameter(Position = 0)][ValidateSet('up', 'stop', 'rebuild', 'reset')][string]$Command = 'up',
    [switch]$Force,
    [switch]$Https,
    [switch]$Http
)
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path -Parent $PSScriptRoot)
$envFile = Join-Path (Get-Location) '.env'
$utf8 = New-Object System.Text.UTF8Encoding($false)
$httpsMarker = Join-Path (Get-Location) '.https'   # present = the gateway runs in HTTPS mode

function Use-ComposeFiles([bool]$withHttps) {
    if ($withHttps) { $env:COMPOSE_PATH_SEPARATOR = ';'; $env:COMPOSE_FILE = 'docker-compose.yml;docker-compose.https.yml' }
}

# Windows PowerShell 5.1 turns native-command stderr into terminating errors under 'Stop'; check $LASTEXITCODE instead.
function Native([scriptblock]$block) {
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { & $block } finally { $ErrorActionPreference = $previous }
}
function Fail([string]$message) { Write-Host ''; Write-Host "ERROR: $message" -ForegroundColor Red; exit 1 }
function Step([string]$message) { Write-Host ''; Write-Host "==> $message" -ForegroundColor Cyan }

function New-Secret([int]$length = 32) {
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    $out = ''
    while ($out.Length -lt $length) {
        $bytes = New-Object byte[] 48
        $rng.GetBytes($bytes)
        $out += ([Convert]::ToBase64String($bytes) -replace '[^A-Za-z0-9]', '')
    }
    return $out.Substring(0, $length)
}

function Test-Prerequisites {
    Step 'Checking prerequisites'
    if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { Fail 'Docker is not installed or not on PATH. Install Docker Desktop and try again.' }
    Native { docker info *> $null }
    if ($LASTEXITCODE -ne 0) { Fail 'The Docker engine is not running. Start Docker Desktop, wait until it says "running", and try again.' }
    Native { docker compose version *> $null }
    if ($LASTEXITCODE -ne 0) { Fail 'Docker Compose v2 is required (the "docker compose" command). Update Docker Desktop.' }
    Write-Host 'Docker and Docker Compose are available.'
}

function Read-EnvFile {
    $values = [ordered]@{}
    $text = ''
    if (Test-Path $envFile) { $text = [System.IO.File]::ReadAllText($envFile) }   # detects BOM / UTF-16
    foreach ($line in ($text -split "`r?`n")) {
        if ($line -match '^\s*([A-Za-z_][A-Za-z0-9_]*)=(.*)$') { $values[$Matches[1]] = $Matches[2] }
    }
    return @{ Text = $text; Values = $values }
}

function Initialize-EnvFile {
    Step 'Preparing .env (secrets stay on this machine and are never committed)'
    $existing = Read-EnvFile
    $v = $existing.Values
    $added = New-Object System.Collections.ArrayList
    function Need([string]$key, [scriptblock]$make) {
        if (-not $v.Contains($key) -or [string]::IsNullOrWhiteSpace($v[$key])) { $v[$key] = & $make; [void]$added.Add($key) }
    }
    Need 'INTERNAL_SECRET' { New-Secret 48 }
    Need 'LEDGER_USER' { 'ledger-svc' }
    Need 'LEDGER_PASSWORD' { New-Secret 32 }
    Need 'MYSQL_ROOT_PASSWORD' {
        # A database created by an earlier version still has the old root password; keep it working until reset.
        $old = Native { docker volume ls -q --filter 'name=mysql-data' 2>$null }
        if ($old) { Write-Host 'Existing database found: keeping its current root password. Run reset-environment to rotate it.' -ForegroundColor Yellow; 'securepay' }
        else { New-Secret 32 }
    }
    foreach ($k in 'USER', 'AUTH', 'CONFIG', 'PAYMENT', 'LEDGER', 'NOTIFICATION') { Need "${k}_DB_PASSWORD" { New-Secret 32 } }
    foreach ($k in 'ADMIN', 'USER', 'AUTH', 'PAYMENT', 'NOTIFICATION') { Need "KAFKA_${k}_PASSWORD" { New-Secret 32 } }
    Need 'AUTH_BOOTSTRAP_ADMIN_USERNAME' { 'admin' }
    Need 'GRAFANA_ADMIN_PASSWORD' { New-Secret 24 }
    Need 'AUTH_BOOTSTRAP_ADMIN_PASSWORD' { 'Aa1' + (New-Secret 20) }
    Need 'AUTH_BOOTSTRAP_ADMIN_EMAIL' { 'admin@securepay.local' }

    $hasBom = $existing.Text.Length -gt 0 -and [int][char]$existing.Text[0] -eq 0xFEFF
    if ($added.Count -gt 0 -or $hasBom) {
        $lines = New-Object System.Collections.ArrayList
        $seen = @{}
        foreach ($line in ($existing.Text.TrimStart([char]0xFEFF) -split "`r?`n")) {
            if ($line -match '^\s*([A-Za-z_][A-Za-z0-9_]*)=') {
                $key = $Matches[1]
                if ($v.Contains($key)) { [void]$lines.Add("$key=$($v[$key])"); $seen[$key] = $true; continue }
            }
            [void]$lines.Add($line)
        }
        while ($lines.Count -gt 0 -and [string]::IsNullOrWhiteSpace($lines[$lines.Count - 1])) { $lines.RemoveAt($lines.Count - 1) }
        foreach ($key in $v.Keys) { if (-not $seen.ContainsKey($key)) { [void]$lines.Add("$key=$($v[$key])") } }
        [System.IO.File]::WriteAllText($envFile, (($lines -join "`n") + "`n"), $utf8)
        if ($added.Count -gt 0) { Write-Host ('Generated: ' + ($added -join ', ')) } else { Write-Host 'Normalised .env encoding.' }
    } else { Write-Host '.env is complete.' }
}

function Get-ComposeUpArgs {
    $args2 = @('up', '-d', '--build', '--wait')
    $help = Native { docker compose up --help 2>&1 | Out-String }
    if ($help -match '--wait-timeout') { $args2 += @('--wait-timeout', '600') }
    return $args2
}

function Show-Failure {
    Write-Host ''
    Native { docker compose ps -a }
    Write-Host ''
    Write-Host 'To see why a service failed:  docker compose logs --tail 80 <service-name>' -ForegroundColor Yellow
    Write-Host 'If port 3000 is already in use, stop whatever is using it and run this again.' -ForegroundColor Yellow
}

function Start-Stack([bool]$noCache) {
    Test-Prerequisites
    if ($Https) { Set-Content -Path $httpsMarker -Value 'https' }
    if ($Http -and (Test-Path $httpsMarker)) { Remove-Item -Force $httpsMarker }
    $useHttps = Test-Path $httpsMarker
    Use-ComposeFiles $useHttps
    Initialize-EnvFile
    if ($noCache) { Step 'Rebuilding images from scratch'; Native { docker compose build --no-cache }; if ($LASTEXITCODE -ne 0) { Show-Failure; Fail 'Image build failed.' } }
    Step 'Building, starting and waiting for every service to be healthy (the first run takes several minutes)'
    $upArgs = Get-ComposeUpArgs
    Native { docker compose @upArgs }
    if ($LASTEXITCODE -ne 0) { Show-Failure; Fail 'The stack did not become healthy.' }
    Step 'Checking the gateway'
    try { $r = Invoke-WebRequest -UseBasicParsing -Uri 'http://localhost:3000/healthz' -TimeoutSec 10; Write-Host "Gateway answered: $($r.StatusCode)" }
    catch { Show-Failure; Fail 'Services are healthy but http://localhost:3000 did not answer.' }
    $cfg = (Read-EnvFile).Values
    Write-Host ''
    Write-Host 'SecurePay Core is running.' -ForegroundColor Green
    if ($useHttps) { Write-Host '  Web app : https://localhost:3443  (self-signed certificate: the browser warns once; choose Advanced, then Continue)' } else { Write-Host '  Web app : http://localhost:3000' }
    Write-Host '  Monitor : http://localhost:3001  (Grafana, user admin, password is GRAFANA_ADMIN_PASSWORD in .env)'
    Write-Host '  Mail    : http://localhost:8025  (Mailpit: every email the platform sends lands here, nothing is delivered outside)'
    Write-Host "  Admin   : $($cfg['AUTH_BOOTSTRAP_ADMIN_USERNAME'])  (password is AUTH_BOOTSTRAP_ADMIN_PASSWORD in .env; you must change it at first sign-in)"
    Write-Host '  Stop    : stop-all.bat  (keeps your data)    Reset: reset-environment.bat  (deletes ALL data)'
}

switch ($Command) {
    'up' { Start-Stack $false }
    'rebuild' { Start-Stack $true }
    'stop' {
        Test-Prerequisites
        Use-ComposeFiles $true
        Step 'Stopping containers (your data is kept)'
        Native { docker compose down }
        if ($LASTEXITCODE -ne 0) { Fail 'Could not stop the stack.' }
        Write-Host 'Stopped. Start again with build-and-run.bat.' -ForegroundColor Green
    }
    'reset' {
        Test-Prerequisites
        Use-ComposeFiles $true
        Write-Host 'This DELETES every database (users, balances, ledger, payments) and Kafka data.' -ForegroundColor Red
        if (-not $Force) {
            $answer = Read-Host 'Type RESET to continue'
            if ($answer -ne 'RESET') { Write-Host 'Cancelled. Nothing was deleted.'; exit 0 }
        }
        Native { docker compose down -v --remove-orphans }
        if ($LASTEXITCODE -ne 0) { Fail 'Could not remove the stack.' }
        $cfg = Read-EnvFile
        if ($cfg.Values['MYSQL_ROOT_PASSWORD'] -eq 'securepay') {
            # The database is gone, so the old well-known root password can be replaced by a random one.
            $text = $cfg.Text -replace '(?m)^MYSQL_ROOT_PASSWORD=securepay\r?$', ('MYSQL_ROOT_PASSWORD=' + (New-Secret 32))
            [System.IO.File]::WriteAllText($envFile, $text, $utf8)
            Write-Host 'Replaced the legacy root password with a random one.'
        }
        Write-Host 'Environment reset. Run build-and-run.bat to start fresh.' -ForegroundColor Green
    }
}
