[CmdletBinding()]
param(
    [string]$EnvFile = ""
)

$ErrorActionPreference = "Stop"

$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$DefaultEnvPath = Join-Path $RepoRoot "BE\.env.qa"
$TargetEnvPath = if ([string]::IsNullOrWhiteSpace($EnvFile)) { $DefaultEnvPath } else { $EnvFile }

if (-not (Test-Path -LiteralPath $TargetEnvPath)) {
    throw "Missing QA env file at '$TargetEnvPath'. Start the QA stack first via .\scripts\qa-up.ps1"
}

function Read-DotEnvMap {
    param([string]$FilePath)
    $map = @{}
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

function Invoke-HttpRaw {
    param(
        [string]$Method,
        [string]$Uri,
        [hashtable]$Headers = @{},
        [string]$JsonBody = ""
    )
    $req = [System.Net.HttpWebRequest]::Create($Uri)
    $req.Method = $Method
    $req.Timeout = 20000
    $req.ReadWriteTimeout = 20000
    $req.AllowAutoRedirect = $false

    foreach ($k in $Headers.Keys) {
        $v = [string]$Headers[$k]
        if ($k -ieq "Accept") {
            $req.Accept = $v
        } elseif ($k -ieq "Content-Type") {
            $req.ContentType = $v
        } elseif ($k -ieq "User-Agent") {
            $req.UserAgent = $v
        } elseif ($k -ieq "Referer") {
            $req.Referer = $v
        } else {
            $req.Headers.Add($k, $v)
        }
    }

    if (-not [string]::IsNullOrEmpty($JsonBody)) {
        if ([string]::IsNullOrEmpty($req.ContentType)) {
            $req.ContentType = "application/json; charset=utf-8"
        }
        $bytes = [System.Text.Encoding]::UTF8.GetBytes($JsonBody)
        $req.ContentLength = $bytes.Length
        $reqStream = $req.GetRequestStream()
        try {
            $reqStream.Write($bytes, 0, $bytes.Length)
        } finally {
            $reqStream.Dispose()
        }
    }

    $resp = $null
    try {
        $resp = [System.Net.HttpWebResponse]$req.GetResponse()
    } catch [System.Net.WebException] {
        if ($null -ne $_.Exception.Response) {
            $resp = [System.Net.HttpWebResponse]$_.Exception.Response
        } else {
            throw
        }
    }

    try {
        $statusCode = [int]$resp.StatusCode
        $respHeaders = @{}
        foreach ($hk in $resp.Headers.AllKeys) {
            if ($null -ne $hk) {
                $respHeaders[$hk.ToLowerInvariant()] = $resp.Headers[$hk]
            }
        }
        $bodyText = ""
        $respStream = $resp.GetResponseStream()
        if ($null -ne $respStream) {
            $reader = New-Object System.IO.StreamReader($respStream, [System.Text.Encoding]::UTF8)
            try {
                $bodyText = $reader.ReadToEnd()
            } finally {
                $reader.Dispose()
            }
        }
        $parsedJson = $null
        if (-not [string]::IsNullOrWhiteSpace($bodyText)) {
            try {
                $parsedJson = $bodyText | ConvertFrom-Json
            } catch {
                $parsedJson = $null
            }
        }
        return [PSCustomObject]@{
            StatusCode = $statusCode
            Headers    = $respHeaders
            Body       = $bodyText
            Json       = $parsedJson
        }
    } finally {
        if ($null -ne $resp) {
            $resp.Close()
        }
    }
}

function Assert-True {
    param([bool]$Condition, [string]$Message)
    if (-not $Condition) {
        throw "SMOKE ASSERTION FAILED: $Message"
    }
}

$qaEnv = Read-DotEnvMap -FilePath $TargetEnvPath
$qaPort = if ($qaEnv.ContainsKey("QA_PORT") -and -not [string]::IsNullOrWhiteSpace($qaEnv["QA_PORT"])) { $qaEnv["QA_PORT"] } else { "8088" }
$sandboxPort = if ($qaEnv.ContainsKey("QA_SANDBOX_PORT") -and -not [string]::IsNullOrWhiteSpace($qaEnv["QA_SANDBOX_PORT"])) { $qaEnv["QA_SANDBOX_PORT"] } else { "8090" }
$hubCoreKey = if ($qaEnv.ContainsKey("QA_HUBCORE_API_KEY") -and -not [string]::IsNullOrWhiteSpace($qaEnv["QA_HUBCORE_API_KEY"])) { $qaEnv["QA_HUBCORE_API_KEY"] } else { "hc_qa_secret_key_2026" }
$adminEmail = $qaEnv["APP_BOOTSTRAP_ADMIN_EMAIL"]
$adminPassword = $qaEnv["APP_BOOTSTRAP_ADMIN_PASSWORD"]

$PortalOrigin = "http://localhost:$qaPort"
$SandboxOrigin = "http://localhost:$sandboxPort"

$createdKeyId = ""
$accessToken = ""

try {
    Write-Host "[1/8] Verifying Nginx edge CSP, security headers, private boundary, and qa-sandbox health..." -ForegroundColor Cyan
    $indexResp = Invoke-HttpRaw -Method "GET" -Uri "$PortalOrigin/index.html"
    Assert-True ($indexResp.StatusCode -eq 200) "Expected 200 on $PortalOrigin/index.html, got $($indexResp.StatusCode)"
    Assert-True ($indexResp.Body.Contains('/theme-init.js')) "index.html must reference /theme-init.js"
    Assert-True ($indexResp.Headers["content-security-policy"] -match "script-src 'self'") "Missing strict script-src 'self' CSP header"
    Assert-True ($indexResp.Headers["x-content-type-options"] -eq "nosniff") "Missing X-Content-Type-Options: nosniff"
    Assert-True ($indexResp.Headers["x-frame-options"] -eq "DENY") "Missing X-Frame-Options: DENY"
    Assert-True ($indexResp.Headers["cross-origin-opener-policy"] -eq "same-origin") "Missing Cross-Origin-Opener-Policy: same-origin"
    Assert-True (-not [string]::IsNullOrWhiteSpace($indexResp.Headers["permissions-policy"])) "Missing Permissions-Policy header"

    $themeJsResp = Invoke-HttpRaw -Method "GET" -Uri "$PortalOrigin/theme-init.js"
    Assert-True ($themeJsResp.StatusCode -eq 200) "Expected 200 on /theme-init.js, got $($themeJsResp.StatusCode)"

    $actuatorEdge = Invoke-HttpRaw -Method "GET" -Uri "$PortalOrigin/actuator/health"
    Assert-True ($actuatorEdge.StatusCode -eq 404) "Expected 404 on edge /actuator/health, got $($actuatorEdge.StatusCode)"

    $internalEdge = Invoke-HttpRaw -Method "GET" -Uri "$PortalOrigin/api/v1/internal"
    Assert-True ($internalEdge.StatusCode -eq 404) "Expected 404 on edge /api/v1/internal, got $($internalEdge.StatusCode)"

    $sandboxHealth = Invoke-HttpRaw -Method "GET" -Uri "$SandboxOrigin/healthz"
    Assert-True ($sandboxHealth.StatusCode -eq 200 -and $sandboxHealth.Json.status -eq "ok") "qa-sandbox /healthz is not healthy"
    Write-Host "  PASS: Edge headers, /theme-init.js, 404 private boundaries, and qa-sandbox health verified." -ForegroundColor Green

    Write-Host "[2/8] Verifying QA Admin browser login (/api/v1/auth/browser/login)..." -ForegroundColor Cyan
    $loginPayload = @{ email = $adminEmail; password = $adminPassword } | ConvertTo-Json -Compress
    $loginResp = Invoke-HttpRaw -Method "POST" -Uri "$PortalOrigin/api/v1/auth/browser/login" -Headers @{
        "Origin"           = $PortalOrigin
        "X-BlueAI-Browser" = "1"
        "Accept"           = "application/json"
    } -JsonBody $loginPayload
    Assert-True ($loginResp.StatusCode -eq 200) "Browser login failed with HTTP $($loginResp.StatusCode): $($loginResp.Body)"
    $accessToken = [string]$loginResp.Json.accessToken
    Assert-True (-not [string]::IsNullOrWhiteSpace($accessToken)) "Browser login did not return accessToken"
    Assert-True ($loginResp.Headers["set-cookie"] -match "blueai_refresh=") "Browser login did not set HttpOnly blueai_refresh cookie"
    Write-Host "  PASS: QA Admin logged in and received JWT + HttpOnly refresh cookie." -ForegroundColor Green

    $authHeaders = @{
        "Authorization" = "Bearer $accessToken"
        "Accept"        = "application/json"
    }

    Write-Host "[3/8] Verifying Mock HubCore test-preview data governance stripping..." -ForegroundColor Cyan
    $botsResp = Invoke-HttpRaw -Method "GET" -Uri "$PortalOrigin/api/v1/studio/bots" -Headers $authHeaders
    Assert-True ($botsResp.StatusCode -eq 200) "GET /api/v1/studio/bots failed with HTTP $($botsResp.StatusCode)"
    $botId = ""
    if ($null -ne $botsResp.Json -and @($botsResp.Json).Count -gt 0) {
        $botId = [string](@($botsResp.Json)[0].id)
    }
    if ([string]::IsNullOrWhiteSpace($botId)) {
        $createBotBody = @{
            name                   = "QA Smoke Governance Bot"
            description            = "Automated smoke test bot for HubCore governance"
            locale                 = "vi"
            timezone               = "Asia/Ho_Chi_Minh"
            includeStarterTemplate = $true
        } | ConvertTo-Json -Compress
        $createdBotResp = Invoke-HttpRaw -Method "POST" -Uri "$PortalOrigin/api/v1/studio/bots" -Headers $authHeaders -JsonBody $createBotBody
        Assert-True ($createdBotResp.StatusCode -eq 201) "POST /api/v1/studio/bots failed with HTTP $($createdBotResp.StatusCode): $($createdBotResp.Body)"
        $botId = [string]$createdBotResp.Json.bot.id
    }
    Assert-True (-not [string]::IsNullOrWhiteSpace($botId)) "Unable to resolve botId for HubCore test-preview"

    $previewBody = @{
        enabled        = $true
        hubCoreUrl     = "http://qa-sandbox:9090"
        apiKey         = $hubCoreKey
        authHeaderName = "X-Api-Key"
        endpointPath   = "/api/v1/context"
        blockedFields  = @("costPrice", "internalMargin", "supplierSecret")
        maxRecords     = 10
        timeoutMs      = 5000
        sampleQuery    = "esim"
    } | ConvertTo-Json -Compress

    $previewResp = Invoke-HttpRaw -Method "POST" -Uri "$PortalOrigin/api/v1/studio/bots/$botId/hubcore/test-preview" -Headers $authHeaders -JsonBody $previewBody
    Assert-True ($previewResp.StatusCode -eq 200) "HubCore test-preview failed with HTTP $($previewResp.StatusCode): $($previewResp.Body)"
    Assert-True ([bool]$previewResp.Json.reachable -eq $true) "HubCore qa-sandbox was not reachable: $($previewResp.Body)"
    Assert-True ([int]$previewResp.Json.returnedRecords -ge 1) "Expected >= 1 filtered record from Mock HubCore"
    $strippedList = @($previewResp.Json.strippedFields | ForEach-Object { [string]$_ })
    Assert-True ($strippedList -contains "costPrice") "Expected 'costPrice' in strippedFields: $($strippedList -join ',')"
    Assert-True ($strippedList -contains "supplierSecret") "Expected 'supplierSecret' in strippedFields: $($strippedList -join ',')"
    Assert-True ($strippedList -contains "apiKey") "Expected built-in sensitive 'apiKey' in strippedFields: $($strippedList -join ',')"
    $serializedFiltered = ($previewResp.Json.filteredDataPreview | ConvertTo-Json -Depth 10 -Compress)
    Assert-True (-not $serializedFiltered.Contains("costPrice")) "filteredDataPreview leaked costPrice!"
    Assert-True (-not $serializedFiltered.Contains("supplierSecret")) "filteredDataPreview leaked supplierSecret!"
    Assert-True (-not $serializedFiltered.Contains("internalMargin")) "filteredDataPreview leaked internalMargin!"
    Write-Host "  PASS: Mock HubCore reachable and sensitive fields (costPrice, internalMargin, supplierSecret, apiKey) stripped." -ForegroundColor Green

    Write-Host "[4/8] Creating Customer Ingestion Key scoped to Partner Sandbox origin ($SandboxOrigin)..." -ForegroundColor Cyan
    $createKeyBody = @{
        name           = "QA Smoke Key $(Get-Date -Format 'HHmmss')"
        allowedOrigins = $SandboxOrigin
        allowEmbedRead = $true
    } | ConvertTo-Json -Compress
    $keyResp = Invoke-HttpRaw -Method "POST" -Uri "$PortalOrigin/api/v1/customers/keys" -Headers $authHeaders -JsonBody $createKeyBody
    Assert-True ($keyResp.StatusCode -eq 201) "POST /api/v1/customers/keys failed with HTTP $($keyResp.StatusCode): $($keyResp.Body)"
    $rawApiKey = [string]$keyResp.Json.rawApiKey
    $embedPublicKey = [string]$keyResp.Json.key.embedPublicKey
    $createdKeyId = [string]$keyResp.Json.key.id
    Assert-True ($rawApiKey.StartsWith("bai_cust_")) "Expected rawApiKey to start with bai_cust_"
    Assert-True (-not [string]::IsNullOrWhiteSpace($embedPublicKey)) "Expected non-empty embedPublicKey"
    Write-Host "  PASS: Customer key created (embedPublicKey=$embedPublicKey)." -ForegroundColor Green

    Write-Host "[5/8] Pushing external CRM customer via qa-sandbox server-to-server webhook..." -ForegroundColor Cyan
    $externalId = "qa_smoke_vip_$(Get-Random -Minimum 1000 -Maximum 9999)"
    $crmPushBody = @{
        customerApiKey = $rawApiKey
        customer       = @{
            externalId       = $externalId
            fullName         = "QA Smoke VIP Customer"
            email            = "$externalId@partner-smoke.test"
            phone            = "+84901112233"
            company          = "BlueAI QA Partner Co"
            country          = "VN"
            interestsSummary = "Enterprise eSIM Japan & Europe bundle"
        }
    } | ConvertTo-Json -Depth 6 -Compress
    $crmPushResp = Invoke-HttpRaw -Method "POST" -Uri "$SandboxOrigin/api/partner/crm/push-single" -JsonBody $crmPushBody
    Assert-True ($crmPushResp.StatusCode -eq 200 -and [bool]$crmPushResp.Json.ok) "CRM push-single failed with HTTP $($crmPushResp.StatusCode): $($crmPushResp.Body)"
    Assert-True ([string]$crmPushResp.Json.data.externalId -eq $externalId) "Unexpected externalId from CRM ingest"
    Write-Host "  PASS: External customer '$externalId' ingested." -ForegroundColor Green

    Write-Host "[6/8] Minting short-lived HMAC viewer token (vtok1.*) via qa-sandbox backend..." -ForegroundColor Cyan
    $mintBody = @{
        customerApiKey = $rawApiKey
        externalId     = $externalId
        ttlSeconds     = 300
    } | ConvertTo-Json -Compress
    $mintResp = Invoke-HttpRaw -Method "POST" -Uri "$SandboxOrigin/api/partner/viewer-token" -JsonBody $mintBody
    Assert-True ($mintResp.StatusCode -eq 200 -and [bool]$mintResp.Json.ok) "Viewer token minting failed with HTTP $($mintResp.StatusCode): $($mintResp.Body)"
    $viewerToken = [string]$mintResp.Json.data.viewerToken
    Assert-True ($viewerToken.StartsWith("vtok1.")) "Expected viewerToken to start with 'vtok1.', got '$viewerToken'"
    Write-Host "  PASS: Minted scoped HMAC viewerToken (vtok1.*)." -ForegroundColor Green

    Write-Host "[7/8] Verifying /profile rejects raw bai_cust_* & mismatched externalId, and accepts valid vtok1.*..." -ForegroundColor Cyan
    $rawKeyAttempt = Invoke-HttpRaw -Method "GET" -Uri "$PortalOrigin/api/v1/embed/customers/$embedPublicKey/profile?externalId=$externalId" -Headers @{
        "Origin"               = $SandboxOrigin
        "Accept"               = "application/json"
        "X-Embed-Viewer-Token" = $rawApiKey
    }
    Assert-True ($rawKeyAttempt.StatusCode -eq 401 -or $rawKeyAttempt.StatusCode -eq 403) "Expected 401/403 when passing raw bai_cust_* to /profile, got $($rawKeyAttempt.StatusCode)"

    $wrongCustomerAttempt = Invoke-HttpRaw -Method "GET" -Uri "$PortalOrigin/api/v1/embed/customers/$embedPublicKey/profile?externalId=other_customer_999" -Headers @{
        "Origin"               = $SandboxOrigin
        "Accept"               = "application/json"
        "X-Embed-Viewer-Token" = $viewerToken
    }
    Assert-True ($wrongCustomerAttempt.StatusCode -eq 401 -or $wrongCustomerAttempt.StatusCode -eq 403) "Expected 401/403 when using vtok1.* for another externalId, got $($wrongCustomerAttempt.StatusCode)"

    $missingOriginAttempt = Invoke-HttpRaw -Method "GET" -Uri "$PortalOrigin/api/v1/embed/customers/$embedPublicKey/profile?externalId=$externalId" -Headers @{
        "Accept"               = "application/json"
        "X-Embed-Viewer-Token" = $viewerToken
    }
    Assert-True ($missingOriginAttempt.StatusCode -eq 403) "Expected 403 when Origin header is missing on origin-restricted key, got $($missingOriginAttempt.StatusCode)"

    $validProfileResp = Invoke-HttpRaw -Method "GET" -Uri "$PortalOrigin/api/v1/embed/customers/$embedPublicKey/profile?externalId=$externalId" -Headers @{
        "Origin"               = $SandboxOrigin
        "Accept"               = "application/json"
        "X-Embed-Viewer-Token" = $viewerToken
    }
    Assert-True ($validProfileResp.StatusCode -eq 200) "Valid viewerToken /profile failed with HTTP $($validProfileResp.StatusCode): $($validProfileResp.Body)"
    Assert-True ([string]$validProfileResp.Json.externalId -eq $externalId) "Profile response externalId mismatch"
    Write-Host "  PASS: /profile enforced Origin, rejected raw bai_cust_* & cross-customer replay, and returned profile for vtok1.*." -ForegroundColor Green

    Write-Host "[8/8] Verifying /collect lead capture and Nginx/backend 429 burst rate limiting..." -ForegroundColor Cyan
    $collectPayload = @{
        fullName         = "QA Capture Visitor"
        email            = "visitor.$(Get-Random -Minimum 1000 -Maximum 9999)@example.org"
        company          = "QA Sandbox Visitor"
        interestsSummary = "Testing public capture form"
        sourceUrl        = "$SandboxOrigin/"
    } | ConvertTo-Json -Compress

    $firstCollect = Invoke-HttpRaw -Method "POST" -Uri "$PortalOrigin/api/v1/embed/customers/$embedPublicKey/collect" -Headers @{
        "Origin" = $SandboxOrigin
        "Accept" = "application/json"
    } -JsonBody $collectPayload
    Assert-True ($firstCollect.StatusCode -eq 200) "Initial /collect failed with HTTP $($firstCollect.StatusCode): $($firstCollect.Body)"

    $saw429 = $false
    $retryAfterHeader = ""
    for ($i = 0; $i -lt 28; $i++) {
        $burstResp = Invoke-HttpRaw -Method "POST" -Uri "$PortalOrigin/api/v1/embed/customers/$embedPublicKey/collect" -Headers @{
            "Origin" = $SandboxOrigin
            "Accept" = "application/json"
        } -JsonBody $collectPayload
        if ($burstResp.StatusCode -eq 429) {
            $saw429 = $true
            $retryAfterHeader = [string]$burstResp.Headers["retry-after"]
            Assert-True ($burstResp.Headers["x-content-type-options"] -eq "nosniff") "429 response missing security headers"
            break
        }
    }
    Assert-True $saw429 "Expected 429 Too Many Requests during /collect burst"
    Assert-True (-not [string]::IsNullOrWhiteSpace($retryAfterHeader)) "Expected Retry-After header on 429 response"
    Write-Host "  PASS: /collect succeeded and burst rate-limit returned HTTP 429 (Retry-After=$retryAfterHeader)." -ForegroundColor Green

    Write-Host ""
    Write-Host "=======================================================================" -ForegroundColor Green
    Write-Host " ALL 8 QA END-TO-END SMOKE ASSERTIONS PASSED" -ForegroundColor Green
    Write-Host "=======================================================================" -ForegroundColor Green
} finally {
    if (-not [string]::IsNullOrWhiteSpace($createdKeyId) -and -not [string]::IsNullOrWhiteSpace($accessToken)) {
        try {
            $null = Invoke-HttpRaw -Method "DELETE" -Uri "$PortalOrigin/api/v1/customers/keys/$createdKeyId" -Headers @{
                "Authorization" = "Bearer $accessToken"
            }
        } catch {
            # Ignore cleanup error on exit.
        }
    }
}
