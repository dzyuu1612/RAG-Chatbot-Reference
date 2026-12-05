[CmdletBinding()]
param(
    [ValidateSet('Plan', 'Generate')]
    [string]$Mode = 'Plan',
    [string]$CurrentEnvFile = '.env',
    [string]$OutputEnvFile = '.env.next',
    [switch]$IUnderstandRotation,
    [switch]$Force
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

if (-not (Test-Path -LiteralPath $CurrentEnvFile)) { throw "Missing $CurrentEnvFile" }
$content = Get-Content -Raw -LiteralPath $CurrentEnvFile
if ($Mode -eq 'Plan') {
    Write-Host 'Secret rotation plan:'
    Write-Host '1. JWT HS256: APP_JWT_SECRET has no dual-key verifier in the current runtime. Rotate in a maintenance window; all active access JWTs become invalid immediately. Keep refresh-token rotation/re-login messaging ready.'
    Write-Host '2. Worker key: APP_WORKER_API_KEY is shared by auth-api and rag-ai. Stop both writers, change the value in one env bundle, validate, then start both together.'
    Write-Host '3. Customer viewer token key: APP_CUSTOMER_VIEWER_TOKEN_SECRET signs short-lived vtok1.* embed profile tokens (1-15m TTL). Rotating invalidates active viewer tokens immediately without affecting JWTs.'
    Write-Host '4. At-rest data encryption key ring: APP_DATA_ENCRYPTION_KEYS uses versioned v<N>:<secret> entries. NEVER delete previous versions while enc:v<N>:... database rows exist! Generate prepends v<N+1>:<newKey>,<existingKeys> and preserves older keys for decryption; back up the full key ring in KMS/age immediately.'
    Write-Host '5. Provider/API keys: revoke the old provider key only after the new value has passed a staging smoke test.'
    Write-Host '6. Rollback: retain the previous sealed env bundle for the approved rollback window; never print it or commit it.'
    Write-Host 'Use -Mode Generate to create .env.next, review it out-of-band, then deploy with ops/deploy.ps1 during the window.'
    return
}
if (-not $IUnderstandRotation) { throw 'Generate only creates a candidate file. Confirm the planned maintenance/rollback window with -IUnderstandRotation.' }
if ((Test-Path -LiteralPath $OutputEnvFile) -and -not $Force) { throw "$OutputEnvFile already exists. Choose a new path or pass -Force after verifying it is safe to overwrite." }

$rng = [Security.Cryptography.RandomNumberGenerator]::Create()
try {
    $jwtBytes = New-Object byte[] 32
    $workerBytes = New-Object byte[] 32
    $saltBytes = New-Object byte[] 32
    $viewerBytes = New-Object byte[] 32
    $dataEncBytes = New-Object byte[] 32
    $rng.GetBytes($jwtBytes)
    $rng.GetBytes($workerBytes)
    $rng.GetBytes($saltBytes)
    $rng.GetBytes($viewerBytes)
    $rng.GetBytes($dataEncBytes)
} finally { $rng.Dispose() }

$preservedEncEntries = [Collections.Generic.List[string]]::new()
$maxEncVersion = 0
$existingEncMatch = [regex]::Match($content, '(?m)^APP_DATA_ENCRYPTION_KEYS=(.*)$')
if ($existingEncMatch.Success) {
    $rawExisting = $existingEncMatch.Groups[1].Value.Trim()
    foreach ($part in @($rawExisting.Split(',') | ForEach-Object { $_.Trim() } | Where-Object { $_.Length -gt 0 })) {
        if ($part -match '(?i)^v\d+:replace-with-' -or $part -match '(?i)^replace-with-') {
            continue
        }
        $verMatch = [regex]::Match($part, '^v(\d+):(.+)$')
        if ($verMatch.Success) {
            $verNum = [int]$verMatch.Groups[1].Value
            if ($verNum -gt $maxEncVersion) { $maxEncVersion = $verNum }
            $preservedEncEntries.Add($part)
        }
    }
}
$newEncEntry = "v$($maxEncVersion + 1):$([Convert]::ToBase64String($dataEncBytes))"
$nextDataEncryptionKeys = if ($preservedEncEntries.Count -gt 0) {
    "$newEncEntry,$($preservedEncEntries -join ',')"
} else {
    $newEncEntry
}

$replacements = [ordered]@{
    'APP_JWT_SECRET' = [Convert]::ToBase64String($jwtBytes)
    'APP_WORKER_API_KEY' = [Convert]::ToBase64String($workerBytes)
    'APP_WIDGET_CLIENT_KEY_SALT' = [Convert]::ToBase64String($saltBytes)
    'APP_CUSTOMER_VIEWER_TOKEN_SECRET' = [Convert]::ToBase64String($viewerBytes)
    'APP_DATA_ENCRYPTION_KEYS' = $nextDataEncryptionKeys
}
foreach ($key in $replacements.Keys) {
    $line = "^$([regex]::Escape($key))=.*$"
    if ($content -match "(?m)$line") {
        $content = [regex]::Replace($content, $line, "$key=$($replacements[$key])", [Text.RegularExpressions.RegexOptions]::Multiline)
    } else {
        $content += "`r`n$key=$($replacements[$key])`r`n"
    }
}
$resolvedOutputPath = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputEnvFile)
[IO.File]::WriteAllText($resolvedOutputPath, $content, [Text.UTF8Encoding]::new($false))
Write-Host "Generated candidate secret bundle at $OutputEnvFile (APP_DATA_ENCRYPTION_KEYS advanced to v$($maxEncVersion + 1) while preserving $($preservedEncEntries.Count) prior key version(s)). Back up in KMS/age before deploying."
