function Assert-ArchivePowerShellVersion {
    param([version]$Version = $PSVersionTable.PSVersion.ToString())
    if ($Version -lt [version]'7.4') {
        throw 'PowerShell 7.4+ is required: native stdout redirection must preserve tar.gz bytes.'
    }
}

function Assert-TarGzipArchive {
    param([Parameter(Mandatory)][string]$Path, [string]$Label = 'Archive')
    if (-not (Get-Command tar -ErrorAction SilentlyContinue)) { throw 'tar is required to validate backup archives.' }
    # Drain the whole listing, not just its first member. Also drain gzip so a
    # damaged trailer cannot be hidden by tar stopping at its end-of-archive.
    & tar -tzf $Path | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "$Label is not a readable tar.gz archive." }
    $inputStream = [IO.File]::OpenRead($Path)
    $gzip = $null
    try {
        $gzip = [IO.Compression.GZipStream]::new($inputStream, [IO.Compression.CompressionMode]::Decompress)
        $gzip.CopyTo([IO.Stream]::Null)
    } catch {
        throw "$Label has an invalid gzip stream."
    } finally {
        if ($null -ne $gzip) { $gzip.Dispose() }
        $inputStream.Dispose()
    }
}

function Invoke-DeploymentProbe {
    param([string]$ComposeNetwork, [string]$Url)
    # No credentials, chat/completion calls, or public backend ports required.
    $output = @(& docker run --rm --network $ComposeNetwork curlimages/curl:8.12.1 --silent --show-error --max-time 5 --write-out '\n%{http_code}' $Url)
    if ($LASTEXITCODE -ne 0 -or $output.Count -lt 1 -or [string]$output[-1] -notmatch '^[1-5][0-9]{2}$') {
        throw "Deployment probe transport failed: $Url"
    }
    $bodyText = if ($output.Count -gt 1) { $output[0..($output.Count - 2)] -join "`n" } else { '' }
    $body = $null
    try { $body = $bodyText | ConvertFrom-Json -ErrorAction Stop } catch { }
    [pscustomobject]@{ StatusCode = [int]$output[-1]; BodyText = $bodyText; Body = $body }
}

function Assert-DeploymentAcceptance {
    param([hashtable]$Responses)
    foreach ($gate in @(@('api', 'UP'), @('rag', 'ready'))) {
        $response = $Responses[$gate[0]]
        $statusProperty = if ($null -ne $response.Body) { $response.Body.PSObject.Properties['status'] } else { $null }
        if ($response.StatusCode -ne 200 -or $null -eq $statusProperty -or $statusProperty.Value -ne $gate[1]) {
            throw "Deployment gate failed: $($gate[0]) must return HTTP 200/status $($gate[1])."
        }
    }
    if ($Responses.frontend.StatusCode -ne 200 -or $Responses.frontend.BodyText -notmatch '(?i)<html(?:\s|>)') {
        throw 'Deployment gate failed: frontend must serve its HTML entry point with HTTP 200.'
    }
    $proxy = $Responses.proxy
    $codeProperty = if ($null -ne $proxy.Body) { $proxy.Body.PSObject.Properties['code'] } else { $null }
    if ($proxy.StatusCode -ne 401 -or $null -eq $codeProperty -or $codeProperty.Value -ne 'AUTHENTICATION_REQUIRED') {
        throw 'Deployment gate failed: frontend anonymous auth/me must reach API and return HTTP 401/AUTHENTICATION_REQUIRED.'
    }
    foreach ($boundary in @('actuator', 'worker')) {
        if ($Responses[$boundary].StatusCode -notin @(403, 404)) {
            throw "Deployment gate failed: frontend must deny private $boundary ingress (HTTP 403/404)."
        }
    }
}

function Wait-ForDeploymentAcceptance {
    param(
        [string]$ComposeNetwork,
        [string]$FrontendComposeNetwork = '',
        [ValidateRange(0, 3600)][int]$TimeoutSeconds = 180
    )
    $effectiveFrontendNetwork = if ([string]::IsNullOrWhiteSpace($FrontendComposeNetwork)) {
        $ComposeNetwork
    } else {
        $FrontendComposeNetwork
    }
    $deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    $lastFailure = 'No acceptance probes completed.'
    do {
        try {
            $responses = @{}
            $probes = @(
                @{ Name = 'api'; Network = $ComposeNetwork; Url = 'http://auth-api:8080/actuator/health' },
                @{ Name = 'rag'; Network = $ComposeNetwork; Url = 'http://rag-ai:8000/readiness' },
                @{ Name = 'frontend'; Network = $effectiveFrontendNetwork; Url = 'http://frontend:80/' },
                @{ Name = 'proxy'; Network = $effectiveFrontendNetwork; Url = 'http://frontend:80/api/v1/auth/me' },
                @{ Name = 'actuator'; Network = $effectiveFrontendNetwork; Url = 'http://frontend:80/actuator/health' },
                @{ Name = 'worker'; Network = $effectiveFrontendNetwork; Url = 'http://frontend:80/api/v1/internal/documents/claim?limit=0' }
            )
            foreach ($probe in $probes) {
                $responses[$probe.Name] = Invoke-DeploymentProbe $probe.Network $probe.Url
            }
            Assert-DeploymentAcceptance $responses
            Write-Host 'Post-start acceptance PASS: API health, RAG operational readiness, frontend HTML/API proxy and private ingress denial.'
            return
        } catch { $lastFailure = $_.Exception.Message }
        if ([DateTime]::UtcNow -ge $deadline) { break }
        Start-Sleep -Seconds 5
    } while ([DateTime]::UtcNow -lt $deadline)
    throw "Post-start acceptance failed within $TimeoutSeconds seconds. $lastFailure Keep external traffic closed; investigate or use an approved rollback."
}

function Assert-ProductionEdgeProxyEnv {
    [CmdletBinding()]
    param(
        [Parameter(Mandatory)][string]$EnvFilePath,
        [switch]$AllowDirectIngress
    )
    if (-not (Test-Path -LiteralPath $EnvFilePath)) {
        throw "Production env file was not found: $EnvFilePath"
    }
    $settings = @{}
    foreach ($rawLine in @(Get-Content -LiteralPath $EnvFilePath)) {
        $trimmed = $rawLine.Trim()
        if ($trimmed.Length -eq 0 -or $trimmed.StartsWith('#')) { continue }
        $eqIndex = $trimmed.IndexOf('=')
        if ($eqIndex -lt 1) { continue }
        $key = $trimmed.Substring(0, $eqIndex).Trim()
        $val = $trimmed.Substring($eqIndex + 1).Trim()
        if (($val.StartsWith('"') -and $val.EndsWith('"')) -or ($val.StartsWith("'") -and $val.EndsWith("'"))) {
            if ($val.Length -ge 2) { $val = $val.Substring(1, $val.Length - 2) }
        }
        $settings[$key] = $val
    }

    foreach ($secretKey in @('APP_DATA_ENCRYPTION_KEYS', 'APP_CUSTOMER_VIEWER_TOKEN_SECRET')) {
        $secretVal = if ($settings.ContainsKey($secretKey)) { [string]$settings[$secretKey] } else { [string][Environment]::GetEnvironmentVariable($secretKey) }
        if ([string]::IsNullOrWhiteSpace($secretVal) -or $secretVal -match '(?i)(^|:)replace-with-') {
            throw "Production configuration error: $secretKey must be set to a real non-placeholder secret before deployment."
        }
    }
    $encVal = if ($settings.ContainsKey('APP_DATA_ENCRYPTION_KEYS')) { [string]$settings['APP_DATA_ENCRYPTION_KEYS'] } else { [string][Environment]::GetEnvironmentVariable('APP_DATA_ENCRYPTION_KEYS') }
    if ($encVal -notmatch '^v\d+:.{32,}') {
        throw 'Production configuration error: APP_DATA_ENCRYPTION_KEYS must use versioned v<N>:<secret> format with 32+ character secrets.'
    }
    $viewerVal = if ($settings.ContainsKey('APP_CUSTOMER_VIEWER_TOKEN_SECRET')) { [string]$settings['APP_CUSTOMER_VIEWER_TOKEN_SECRET'] } else { [string][Environment]::GetEnvironmentVariable('APP_CUSTOMER_VIEWER_TOKEN_SECRET') }
    if ($viewerVal.Trim().Length -lt 32) {
        throw 'Production configuration error: APP_CUSTOMER_VIEWER_TOKEN_SECRET must be at least 32 characters.'
    }

    $requireCidrsRaw = if ($settings.ContainsKey('NGINX_REQUIRE_TRUSTED_PROXY_CIDRS')) { [string]$settings['NGINX_REQUIRE_TRUSTED_PROXY_CIDRS'] } else { 'true' }
    $trustCloudflareRaw = if ($settings.ContainsKey('NGINX_TRUST_CLOUDFLARE_IPS')) { [string]$settings['NGINX_TRUST_CLOUDFLARE_IPS'] } else { 'false' }
    $requireCidrs = $requireCidrsRaw -notmatch '^(?i:false|0|no|off)$'
    $trustCloudflare = $trustCloudflareRaw -match '^(?i:true|1|yes|on)$'
    $cidrsRaw = if ($settings.ContainsKey('NGINX_TRUSTED_PROXY_CIDRS')) { [string]$settings['NGINX_TRUSTED_PROXY_CIDRS'] } else { [string][Environment]::GetEnvironmentVariable('NGINX_TRUSTED_PROXY_CIDRS') }

    if (-not $AllowDirectIngress -and $requireCidrs -and [string]::IsNullOrWhiteSpace($cidrsRaw) -and -not $trustCloudflare) {
        throw 'Production configuration error: NGINX_TRUSTED_PROXY_CIDRS must be set (e.g. 172.30.249.1/32 for Host Nginx on public_ingress) unless -AllowDirectIngress or NGINX_REQUIRE_TRUSTED_PROXY_CIDRS=false is explicitly configured.'
    }
    if (-not [string]::IsNullOrWhiteSpace($cidrsRaw)) {
        $entries = @($cidrsRaw.Split(',') | ForEach-Object { $_.Trim() } | Where-Object { $_.Length -gt 0 })
        foreach ($entry in $entries) {
            if ($entry -match '(?i)replace-with-' -or $entry -match '\*' -or $entry -match '/0$' -or $entry -in @('0.0.0.0', '::', '0:0:0:0:0:0:0:0')) {
                throw "Production configuration error: NGINX_TRUSTED_PROXY_CIDRS contains forbidden placeholder or wildcard '$entry'."
            }
        }
        $nonLoopback = @($entries | Where-Object { $_ -notin @('127.0.0.1', '127.0.0.1/32', '::1', '::1/128') })
        if ($entries.Count -gt 0 -and $nonLoopback.Count -eq 0 -and -not $trustCloudflare -and -not $AllowDirectIngress) {
            throw 'Production configuration error: NGINX_TRUSTED_PROXY_CIDRS contains only container loopback (127.0.0.1/32). Host Nginx traffic over Docker bridge arrives from PUBLIC_INGRESS_GATEWAY (default 172.30.249.1/32), not 127.0.0.1.'
        }
    }
}

function Assert-ImmutableRollbackComposeConfig {
    [CmdletBinding()]
    param([Parameter(Mandatory)][string]$RenderedConfig)

    try {
        $config = $RenderedConfig | ConvertFrom-Json -ErrorAction Stop
    } catch {
        throw 'Rollback Compose config is not valid JSON.'
    }
    if ([string]$config.name -ne 'blueai-auth') {
        throw "Rollback bundle must target Compose project 'blueai-auth'."
    }

    foreach ($serviceName in @('auth-api', 'rag-ai', 'frontend')) {
        $serviceProperty = $config.services.PSObject.Properties[$serviceName]
        if ($null -eq $serviceProperty) {
            throw "Rollback bundle is missing application service '$serviceName'."
        }
        $service = $serviceProperty.Value
        if ($null -ne $service.PSObject.Properties['build']) {
            throw "Rollback service '$serviceName' still has a build context; rollback must use previously published immutable images."
        }
        $image = [string]$service.PSObject.Properties['image'].Value
        if ($image -notmatch '@sha256:[a-fA-F0-9]{64}$') {
            throw "Rollback service '$serviceName' must use an image pinned by sha256 digest."
        }
    }
}
