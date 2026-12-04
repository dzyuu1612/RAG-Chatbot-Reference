[CmdletBinding()]
param(
    [switch]$RegenerateEnv,
    [switch]$SkipBuild,
    [int]$TimeoutSeconds = 240
)

$ErrorActionPreference = "Stop"

$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$BeDir = Join-Path $RepoRoot "BE"
$ComposeBase = Join-Path $BeDir "compose.yaml"
$ComposeQa = Join-Path $BeDir "compose.qa.yaml"
$EnvExamplePath = Join-Path $BeDir ".env.qa.example"
$EnvQaPath = Join-Path $BeDir ".env.qa"
$RagDotEnvPath = Join-Path $RepoRoot "feature-rag-chatbot\rag-chatbot\.env"

function New-RandomBytes {
    param([int]$Length = 32)
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $bytes = New-Object byte[] $Length
        $rng.GetBytes($bytes)
        return ,$bytes
    } finally {
        $rng.Dispose()
    }
}

function New-RandomBase64 {
    param([int]$ByteLength = 48)
    $bytes = New-RandomBytes -Length $ByteLength
    return [Convert]::ToBase64String($bytes)
}

function New-RandomHex {
    param([int]$ByteLength = 32)
    $bytes = New-RandomBytes -Length $ByteLength
    return ([BitConverter]::ToString($bytes) -replace "-", "").ToLowerInvariant()
}

function New-RandomAlphaNum {
    param([int]$Length = 32)
    $alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
    $bytes = New-RandomBytes -Length $Length
    $chars = New-Object char[] $Length
    for ($i = 0; $i -lt $Length; $i++) {
        $chars[$i] = $alphabet[$bytes[$i] % $alphabet.Length]
    }
    return -join $chars
}

function Read-DotEnvMap {
    param([string]$FilePath)
    $map = @{}
    if (-not (Test-Path -LiteralPath $FilePath)) {
        return $map
    }
    foreach ($line in [System.IO.File]::ReadAllLines($FilePath, [System.Text.Encoding]::UTF8)) {
        $trimmed = $line.Trim()
        if ([string]::IsNullOrWhiteSpace($trimmed) -or $trimmed.StartsWith("#")) {
            continue
        }
        $eqIdx = $trimmed.IndexOf("=")
        if ($eqIdx -lt 1) {
            continue
        }
        $key = $trimmed.Substring(0, $eqIdx).Trim()
        $val = $trimmed.Substring($eqIdx + 1).Trim()
        if (($val.StartsWith('"') -and $val.EndsWith('"')) -or ($val.StartsWith("'") -and $val.EndsWith("'"))) {
            if ($val.Length -ge 2) {
                $val = $val.Substring(1, $val.Length - 2)
            }
        }
        $map[$key] = $val
    }
    return $map
}

function Resolve-ExistingGoogleApiKey {
    foreach ($envVar in @($env:GOOGLE_API_KEY, $env:GEMINI_API_KEY)) {
        if (-not [string]::IsNullOrWhiteSpace($envVar)) {
            return $envVar.Trim()
        }
    }
    foreach ($candidatePath in @($EnvQaPath, $RagDotEnvPath, (Join-Path $BeDir ".env"))) {
        if (Test-Path -LiteralPath $candidatePath) {
            $envMap = Read-DotEnvMap -FilePath $candidatePath
            foreach ($k in @("GOOGLE_API_KEY", "GEMINI_API_KEY")) {
                if ($envMap.ContainsKey($k) -and -not [string]::IsNullOrWhiteSpace($envMap[$k]) -and $envMap[$k] -ne "qa-placeholder-set-real-gemini-api-key") {
                    return $envMap[$k]
                }
            }
        }
    }
    return "qa-placeholder-set-real-gemini-api-key"
}

function Set-EnvLineValue {
    param(
        [string[]]$Lines,
        [string]$Key,
        [string]$Value
    )
    $updated = $false
    $result = New-Object System.Collections.Generic.List[string]
    foreach ($line in $Lines) {
        if ($line -match "^\s*$([Regex]::Escape($Key))\s*=") {
            $result.Add("$Key=$Value")
            $updated = $true
        } else {
            $result.Add($line)
        }
    }
    if (-not $updated) {
        $result.Add("$Key=$Value")
    }
    return ,$result.ToArray()
}

if (-not (Test-Path -LiteralPath $EnvExamplePath)) {
    throw "Missing template file: $EnvExamplePath"
}

$resolvedGoogleKey = Resolve-ExistingGoogleApiKey

if ((-not (Test-Path -LiteralPath $EnvQaPath)) -or $RegenerateEnv) {
    Write-Host "[qa-up] Generating isolated BE/.env.qa with fresh CSPRNG secrets..." -ForegroundColor Cyan
    $lines = [System.IO.File]::ReadAllLines($EnvExamplePath, [System.Text.Encoding]::UTF8)
    $lines = Set-EnvLineValue -Lines $lines -Key "DB_PASSWORD" -Value (New-RandomAlphaNum -Length 32)
    $lines = Set-EnvLineValue -Lines $lines -Key "MYSQL_ROOT_PASSWORD" -Value (New-RandomAlphaNum -Length 32)
    $lines = Set-EnvLineValue -Lines $lines -Key "REDIS_PASSWORD" -Value (New-RandomAlphaNum -Length 32)
    $lines = Set-EnvLineValue -Lines $lines -Key "APP_JWT_SECRET" -Value (New-RandomBase64 -ByteLength 48)
    $lines = Set-EnvLineValue -Lines $lines -Key "APP_WORKER_API_KEY" -Value (New-RandomHex -ByteLength 32)
    $lines = Set-EnvLineValue -Lines $lines -Key "APP_WIDGET_CLIENT_KEY_SALT" -Value (New-RandomHex -ByteLength 32)
    $lines = Set-EnvLineValue -Lines $lines -Key "APP_BOOTSTRAP_ADMIN_PASSWORD" -Value ("QaAdmin!" + (New-RandomAlphaNum -Length 20))
    if (-not [string]::IsNullOrWhiteSpace($resolvedGoogleKey)) {
        $lines = Set-EnvLineValue -Lines $lines -Key "GOOGLE_API_KEY" -Value $resolvedGoogleKey
    }
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    [System.IO.File]::WriteAllLines($EnvQaPath, $lines, $utf8NoBom)
} elseif (-not [string]::IsNullOrWhiteSpace($resolvedGoogleKey)) {
    $currentMap = Read-DotEnvMap -FilePath $EnvQaPath
    if (-not $currentMap.ContainsKey("GOOGLE_API_KEY") -or [string]::IsNullOrWhiteSpace($currentMap["GOOGLE_API_KEY"]) -or $currentMap["GOOGLE_API_KEY"] -eq "qa-placeholder-set-real-gemini-api-key") {
        $lines = [System.IO.File]::ReadAllLines($EnvQaPath, [System.Text.Encoding]::UTF8)
        $lines = Set-EnvLineValue -Lines $lines -Key "GOOGLE_API_KEY" -Value $resolvedGoogleKey
        $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
        [System.IO.File]::WriteAllLines($EnvQaPath, $lines, $utf8NoBom)
    }
}

$qaEnv = Read-DotEnvMap -FilePath $EnvQaPath
$qaPort = if ($qaEnv.ContainsKey("QA_PORT") -and -not [string]::IsNullOrWhiteSpace($qaEnv["QA_PORT"])) { $qaEnv["QA_PORT"] } else { "8088" }
$sandboxPort = if ($qaEnv.ContainsKey("QA_SANDBOX_PORT") -and -not [string]::IsNullOrWhiteSpace($qaEnv["QA_SANDBOX_PORT"])) { $qaEnv["QA_SANDBOX_PORT"] } else { "8090" }
$hubCoreKey = if ($qaEnv.ContainsKey("QA_HUBCORE_API_KEY") -and -not [string]::IsNullOrWhiteSpace($qaEnv["QA_HUBCORE_API_KEY"])) { $qaEnv["QA_HUBCORE_API_KEY"] } else { "hc_qa_secret_key_2026" }
$adminEmail = if ($qaEnv.ContainsKey("APP_BOOTSTRAP_ADMIN_EMAIL")) { $qaEnv["APP_BOOTSTRAP_ADMIN_EMAIL"] } else { "qa-admin@blueai.vn" }
$adminPassword = if ($qaEnv.ContainsKey("APP_BOOTSTRAP_ADMIN_PASSWORD")) { $qaEnv["APP_BOOTSTRAP_ADMIN_PASSWORD"] } else { "(see BE/.env.qa)" }
$hasGoogleKey = $qaEnv.ContainsKey("GOOGLE_API_KEY") -and (-not [string]::IsNullOrWhiteSpace($qaEnv["GOOGLE_API_KEY"])) -and ($qaEnv["GOOGLE_API_KEY"] -ne "qa-placeholder-set-real-gemini-api-key")

$composeArgs = @(
    "compose",
    "-f", $ComposeBase,
    "-f", $ComposeQa,
    "--env-file", $EnvQaPath,
    "up", "-d"
)
if (-not $SkipBuild) {
    $composeArgs += "--build"
}

Write-Host "[qa-up] Starting isolated Docker stack 'blueai-qa'..." -ForegroundColor Cyan
& docker @composeArgs
if ($LASTEXITCODE -ne 0) {
    throw "docker compose up failed with exit code $LASTEXITCODE"
}

$expectedServices = @("mysql", "redis", "rag-ai", "auth-api", "frontend", "qa-sandbox")
$deadline = (Get-Date).AddSeconds($TimeoutSeconds)

Write-Host "[qa-up] Waiting up to ${TimeoutSeconds}s for all 6 QA services to report healthy..." -ForegroundColor Cyan
$allHealthy = $false
while ((Get-Date) -lt $deadline) {
    $healthyCount = 0
    $statusSummary = New-Object System.Collections.Generic.List[string]
    foreach ($svc in $expectedServices) {
        $cid = (& docker compose -f $ComposeBase -f $ComposeQa --env-file $EnvQaPath ps -q $svc 2>$null)
        if ([string]::IsNullOrWhiteSpace($cid)) {
            $statusSummary.Add("${svc}=starting")
            continue
        }
        $cidTrim = ($cid | Select-Object -First 1).ToString().Trim()
        $health = (& docker inspect --format "{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}" $cidTrim 2>$null)
        $healthTrim = if ($null -ne $health) { $health.ToString().Trim() } else { "unknown" }
        $statusSummary.Add("${svc}=${healthTrim}")
        if ($healthTrim -eq "healthy") {
            $healthyCount++
        } elseif ($healthTrim -eq "exited" -or $healthTrim -eq "dead") {
            throw "Service '$svc' exited unexpectedly. Inspect logs via: docker compose -f BE/compose.yaml -f BE/compose.qa.yaml --env-file BE/.env.qa logs $svc"
        }
    }

    if ($healthyCount -eq $expectedServices.Count) {
        $allHealthy = $true
        break
    }
    Write-Host ("  -> " + ($statusSummary -join " | ")) -ForegroundColor DarkGray
    Start-Sleep -Seconds 4
}

if (-not $allHealthy) {
    throw "Timed out after ${TimeoutSeconds}s waiting for QA stack healthchecks. Run: docker compose -f BE/compose.yaml -f BE/compose.qa.yaml --env-file BE/.env.qa ps"
}

$googleKeyStatus = if ($hasGoogleKey) { "[Configured - value redacted]" } else { "[Empty - set GOOGLE_API_KEY in BE/.env.qa for live Gemini generation]" }

Write-Host ""
Write-Host "=======================================================================" -ForegroundColor Green
Write-Host " BlueAI QA / Tester Sandbox Environment Ready (Project: blueai-qa)" -ForegroundColor Green
Write-Host "=======================================================================" -ForegroundColor Green
Write-Host "  QA Portal (Nginx Edge)      : http://localhost:$qaPort"
Write-Host "  Partner Sandbox & Workbench : http://localhost:$sandboxPort"
Write-Host "  Mock HubCore Internal URL   : http://qa-sandbox:9090"
Write-Host "  Mock HubCore Header & Key   : X-Api-Key: $hubCoreKey"
Write-Host "  QA Admin Email              : $adminEmail"
Write-Host "  QA Admin Password           : $adminPassword"
Write-Host "  Gemini Provider Key         : $googleKeyStatus"
Write-Host "-----------------------------------------------------------------------"
Write-Host "  Run automated smoke checks  : .\scripts\qa-smoke-test.ps1"
Write-Host "  Stop QA stack               : .\scripts\qa-down.ps1"
Write-Host "  Stop & wipe QA volumes      : .\scripts\qa-down.ps1 -ResetVolumes"
Write-Host "======================================================================="
