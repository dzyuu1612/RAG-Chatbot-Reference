[CmdletBinding()]
param(
    [ValidateSet('Validate', 'Deploy', 'Rollback')]
    [string]$Action = 'Validate',
    [string]$ComposeNetwork = 'blueai-auth_default',
    [string]$FrontendComposeNetwork = '',
    [ValidateRange(0, 3600)][int]$AcceptanceTimeoutSeconds = 180,
    [string]$RollbackComposeDir,
    [switch]$NoBuild,
    [switch]$AllowDirectIngress,
    [switch]$IUnderstandRollback,
    [string[]]$ComposeFile = @('compose.yaml', 'compose.production.yaml'),
    [string]$EnvFile = '.env'
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'deploy-helpers.ps1')
$beRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
Push-Location $beRoot
$isProductionCompose = @($ComposeFile | Where-Object { $_ -match 'compose\.production\.ya?ml$' }).Count -gt 0
$effectiveFrontendNetwork = if (-not [string]::IsNullOrWhiteSpace($FrontendComposeNetwork)) {
    $FrontendComposeNetwork
} elseif ($isProductionCompose) {
    'blueai-auth_edge_proxy'
} else {
    $ComposeNetwork
}
$composeArgs = @()
foreach ($file in $ComposeFile) { $composeArgs += @('-f', $file) }
if (Test-Path -LiteralPath $EnvFile) { $composeArgs += @('--env-file', $EnvFile) }

function Invoke-Compose {
    param([string[]]$Arguments)
    & docker compose @composeArgs @Arguments
    if ($LASTEXITCODE -ne 0) { throw "docker compose failed: $($Arguments -join ' ')" }
}

function Wait-ForHealthy {
    param([int]$TimeoutSeconds = 180)
    # /ready remains Compose's non-cyclic startup gate; /readiness is checked
    # only after the stack has started and the worker can successfully poll API.
    # In production Compose, frontend is isolated on blueai-auth_edge_proxy while
    # auth-api and rag-ai health/readiness probes run on blueai-auth_default.
    Wait-ForDeploymentAcceptance `
        -ComposeNetwork $ComposeNetwork `
        -FrontendComposeNetwork $effectiveFrontendNetwork `
        -TimeoutSeconds $TimeoutSeconds
}

try {
    if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { throw 'docker is required.' }
    if ($Action -eq 'Validate') {
        if ($isProductionCompose -and (Test-Path -LiteralPath $EnvFile)) {
            Assert-ProductionEdgeProxyEnv -EnvFilePath $EnvFile -AllowDirectIngress:$AllowDirectIngress
        }
        Invoke-Compose @('config', '--quiet')
        Write-Host 'Compose validation PASS. No services changed.'
        return
    }
    if ($Action -eq 'Deploy') {
        if ($isProductionCompose -and (Test-Path -LiteralPath $EnvFile)) {
            Assert-ProductionEdgeProxyEnv -EnvFilePath $EnvFile -AllowDirectIngress:$AllowDirectIngress
        }
        Invoke-Compose @('config', '--quiet')
        $upArgs = @('up', '-d', '--remove-orphans')
        if (-not $NoBuild) { $upArgs += '--build' }
        Invoke-Compose $upArgs
        Wait-ForHealthy -TimeoutSeconds $AcceptanceTimeoutSeconds
        Write-Host 'Deploy PASS. Run ops/security-e2e.mjs and the staging load test before promoting traffic.'
        return
    }
    if (-not $RollbackComposeDir) { throw '-RollbackComposeDir must point to the previously approved immutable compose bundle.' }
    if (-not $IUnderstandRollback) { throw 'Rollback changes the running deployment. Re-run with -IUnderstandRollback.' }
    $rollbackPath = (Resolve-Path $RollbackComposeDir).Path
    $rollbackFiles = @(
        (Join-Path $rollbackPath 'compose.yaml'),
        (Join-Path $rollbackPath 'compose.production.yaml')
    )
    foreach ($file in $rollbackFiles) { if (-not (Test-Path $file)) { throw "Rollback bundle is missing $file" } }
    $rollbackArgs = @('-f', $rollbackFiles[0], '-f', $rollbackFiles[1])
    if (Test-Path (Join-Path $rollbackPath '.env')) { $rollbackArgs += @('--env-file', (Join-Path $rollbackPath '.env')) }
    $renderedRollbackConfig = & docker compose @rollbackArgs config --format json
    if ($LASTEXITCODE -ne 0) { throw 'Rollback compose bundle failed validation.' }
    Assert-ImmutableRollbackComposeConfig -RenderedConfig ($renderedRollbackConfig -join "`n")
    & docker compose @rollbackArgs up -d --remove-orphans
    if ($LASTEXITCODE -ne 0) { throw 'Rollback start failed.' }
    Wait-ForHealthy -TimeoutSeconds $AcceptanceTimeoutSeconds
    Write-Host 'Rollback PASS. Previous approved compose bundle passed post-start readiness and frontend ingress acceptance.'
} finally {
    Pop-Location
}
