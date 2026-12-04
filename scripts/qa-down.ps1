[CmdletBinding()]
param(
    [switch]$ResetVolumes,
    [switch]$RemoveEnv
)

$ErrorActionPreference = "Stop"

$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$BeDir = Join-Path $RepoRoot "BE"
$ComposeBase = Join-Path $BeDir "compose.yaml"
$ComposeQa = Join-Path $BeDir "compose.qa.yaml"
$EnvQaPath = Join-Path $BeDir ".env.qa"
$EnvExamplePath = Join-Path $BeDir ".env.qa.example"

$envFileToUse = if (Test-Path -LiteralPath $EnvQaPath) { $EnvQaPath } else { $EnvExamplePath }

$downArgs = @(
    "compose",
    "-f", $ComposeBase,
    "-f", $ComposeQa,
    "--env-file", $envFileToUse,
    "down",
    "--remove-orphans"
)

if ($ResetVolumes) {
    Write-Host "[qa-down] Stopping 'blueai-qa' and removing isolated QA volumes (dev/prod volumes untouched)..." -ForegroundColor Yellow
    $downArgs += "-v"
} else {
    Write-Host "[qa-down] Stopping 'blueai-qa' containers (preserving QA volumes)..." -ForegroundColor Cyan
}

& docker @downArgs
if ($LASTEXITCODE -ne 0) {
    throw "docker compose down failed with exit code $LASTEXITCODE"
}

if ($RemoveEnv -and (Test-Path -LiteralPath $EnvQaPath)) {
    Remove-Item -LiteralPath $EnvQaPath -Force
    Write-Host "[qa-down] Removed BE/.env.qa." -ForegroundColor Yellow
}

Write-Host "[qa-down] QA stack stopped cleanly." -ForegroundColor Green
