param(
    [ValidateSet('Validate', 'Build', 'Up', 'Status', 'Logs', 'Down')]
    [string]$Action = 'Status',
    [ValidateSet('Infra', 'Platform', 'App', 'Full', 'Config')]
    [string]$Scope = 'Full',
    [ValidateSet('Supabase', 'Test')]
    [string]$Environment = 'Supabase',
    [switch]$Test,
    [switch]$SupabaseDev,
    [string[]]$Service = @(),
    [ValidateRange(1, 16)]
    [int]$BuildParallel = 2,
    [ValidateRange(1, 16)]
    [int]$StartBatch = 3
)
$ErrorActionPreference = 'Stop'
# Windows PowerShell 5.1: when this script's output is redirected (a log, Tee-Object, a tool), every stderr line of a
# native command becomes an ErrorRecord and 'Stop' ends the script at Compose's first progress line. Native commands
# go through Invoke-Native: stderr lines are passed to stderr as text and success is decided by $LASTEXITCODE only.
function Invoke-Native {
    $ErrorActionPreference = 'Continue'
    $exe, $rest = $args
    & $exe @rest 2>&1 | ForEach-Object {
        if ($_ -is [System.Management.Automation.ErrorRecord]) { [Console]::Error.WriteLine($_.ToString()) } else { $_ }
    }
}
if ($Test -and $SupabaseDev) { throw 'Choose one environment: Supabase or Test.' }
if ($Test) {
    if ($PSBoundParameters.ContainsKey('Environment') -and $Environment -ne 'Test') { throw 'Conflicting environment selectors.' }
    $Environment = 'Test'
}
if ($SupabaseDev -and $Environment -ne 'Supabase') { throw 'Conflicting environment selectors.' }
# Supabase: docker/.env + docker-compose.supabase.yml (hosted databases, local Redis/RabbitMQ/Mailpit).
# Test: docker/.env.test + docker-compose.test.yml (isolated postgres-test); never reads the main .env.
if ($Environment -eq 'Supabase') {
    $envFile = Join-Path $PSScriptRoot '.env'
    if (!(Test-Path -LiteralPath $envFile)) { throw 'Configure docker/.env from .env.example first.' }
    $project = 'checkinn'
    $overlay = 'docker-compose.supabase.yml'
} else {
    $envFile = Join-Path $PSScriptRoot '.env.test'
    if (!(Test-Path -LiteralPath $envFile)) { throw 'Configure docker/.env.test from .env.test.example first.' }
    $project = 'checkinn-test'
    $overlay = 'docker-compose.test.yml'
}
# The agent's Gemini key and operator attestations come only from the shell: an env file must not define them.
# Names only (-Quiet): no value is read into output.
$shellOnly = '^\s*(GEMINI_API_KEY|AGENT_GEMINI_MODEL_VERIFICATION|AGENT_GEMINI_ACCOUNT_REGION_FREE_TIER_VERIFICATION|AGENT_GEMINI_DATA_TERMS_VERIFICATION|AGENT_GEMINI_QUOTA_BILLING_VERIFICATION|AGENT_GEMINI_TRANSPORT_ACCEPTANCE)\s*='
if (Select-String -LiteralPath $envFile -Pattern $shellOnly -Quiet) {
    throw "Remove the Gemini key/attestations from $(Split-Path -Leaf $envFile); set them only in the shell environment."
}
$composeArgs = @('compose', '--project-directory', $PSScriptRoot, '--env-file', $envFile,
    '-p', $project, '-f', (Join-Path $PSScriptRoot 'docker-compose.yml'),
    '-f', (Join-Path $PSScriptRoot $overlay))
if ($Scope -in @('App', 'Full')) { $composeArgs += @('--profile', 'app') }
if ($Scope -eq 'Full') { $composeArgs += @('--profile', 'web', '--profile', 'config') }
if ($Scope -eq 'Config') { $composeArgs += @('--profile', 'config') }
$services = @()
if ($Scope -eq 'Infra') {
    $services = @('redis', 'rabbitmq', 'mailpit')
    if ($Environment -eq 'Test') { $services += 'postgres-test' }
}
if ($Scope -eq 'Config') { $services = @('config-server') }
if ($Service.Count) { $services = $Service }

function Split-Batches([string[]]$Items, [int]$Size) {
    for ($i = 0; $i -lt $Items.Count; $i += $Size) {
        ,@($Items[$i..([Math]::Min($i + $Size, $Items.Count) - 1)])
    }
}
function Invoke-ComposeBatches([string[][]]$Batches, [string[]]$Command) {
    foreach ($batch in $Batches) {
        Write-Host ("[{0}] {1}" -f ($Command -join ' '), ($batch -join ', '))
        Invoke-Native docker @composeArgs @Command @batch
        if ($LASTEXITCODE -ne 0) { throw "Docker command failed for: $($batch -join ', ') (exit $LASTEXITCODE)." }
    }
}

if ($Action -in @('Validate', 'Build', 'Up')) {
    # Inspect resolved configuration without printing credentials. Shell env overrides .env.
    $configText = Invoke-Native docker @composeArgs config --format json
    if ($LASTEXITCODE -ne 0) { throw 'Compose configuration failed.' }
    $config = ($configText -join "`n") | ConvertFrom-Json
    $known = @($config.services.PSObject.Properties.Name)
    foreach ($name in $Service) {
        if ($name -notin $known) { throw "Unknown service '$name' for scope $Scope; pass -Scope App/Full for app services." }
    }
    foreach ($owner in @('user','hotel','booking','revenue','regulations','order')) {
        if ($Environment -ne 'Test') { break }
        $serviceEnv = $config.services."$owner-service".environment
        if ($null -eq $serviceEnv) { continue } # Infra/Config scopes contain no SQL services.
        if ($serviceEnv.SPRING_DATASOURCE_URL -cne "jdbc:postgresql://postgres-test:5432/checkinn_$owner" -or
            $serviceEnv.SPRING_DATASOURCE_USERNAME -cne 'checkinn_test') {
            throw 'Test requires the isolated postgres-test container; refused another database target.'
        }
    }
}
if ($Action -eq 'Up' -and $Scope -in @('App','Full','Platform')) {
    # Both daily modes use the same loopback app ports. Never switch implicitly.
    # Label filters instead of a --format template: Windows PowerShell 5.1 strips embedded quotes from native arguments.
    $onPort = @(Invoke-Native docker ps -q --filter publish=8080)
    if ($LASTEXITCODE -ne 0) { throw 'Cannot inspect existing Docker application ports.' }
    $ownOnPort = @(Invoke-Native docker ps -q --filter publish=8080 --filter label=com.docker.compose.project=$project)
    if ($LASTEXITCODE -ne 0) { throw 'Cannot inspect existing Docker application ports.' }
    if ($onPort.Count -gt $ownOnPort.Count) { throw "Another application stack is using port 8080; stop it before starting $Environment." }
}
if ($Action -eq 'Up' -and $Scope -in @('App', 'Full')) {
    $secret = $config.services.'auth-service'.environment.SECRET_KEY
    if ([string]::IsNullOrWhiteSpace($secret) -or $secret.Length -lt 32) {
        throw "Set a SECRET_KEY of at least 32 ASCII characters in $(Split-Path -Leaf $envFile)."
    }
    if ($Environment -eq 'Test') { foreach ($service in @('user-service', 'hotel-service', 'booking-service', 'revenue-service', 'regulations-service', 'place-service', 'travel-social-service', 'transport-service', 'tour-service', 'order-service')) {
        $serviceEnv = $config.services.$service.environment
        if ([string]::IsNullOrWhiteSpace($serviceEnv.SPRING_DATASOURCE_PASSWORD)) {
            throw "Configure TEST_POSTGRES_PASSWORD in docker/.env.test for $service."
        }
    } }
    $mediaEnv = $config.services.'media-service'.environment
    if (!$mediaEnv.SUPABASE_URL -or !$mediaEnv.SUPABASE_SERVICE_ROLE_KEY) {
        throw 'Configure SUPABASE_URL and SUPABASE_SERVICE_ROLE_KEY (storage) before starting App/Full.'
    }
    if (!$config.services.'notification-service'.environment.SPRING_MAIL_HOST) {
        throw 'Configure MAIL_HOST and SMTP credentials before starting App/Full.'
    }
    if ($Scope -eq 'Full' -and !$config.services.frontend.environment.NEXTAUTH_SECRET) {
        throw 'Set NEXTAUTH_SECRET before starting Full.'
    }
}

# Supabase: services whose own database is not configured in docker/.env are left out of App/Full
# (place, social, transport, tour, order have no hosted project by default).
$skipped = @()
if ($Environment -eq 'Supabase' -and !$Service.Count) {
    $optional = @{ 'place-service'='PLACE'; 'travel-social-service'='SOCIAL'; 'transport-service'='TRANSPORT'; 'tour-service'='TOUR'; 'order-service'='ORDER' }
    foreach ($name in $optional.Keys) {
        if (!(Select-String -LiteralPath $envFile -Pattern ('^\s*' + $optional[$name] + '_DB_URL\s*=\s*\S') -Quiet)) { $skipped += $name }
    }
    if ($skipped.Count -and $Action -in @('Build', 'Up')) { Write-Host ('Skipped (no *_DB_URL in docker/.env): ' + ($skipped -join ', ')) }
}

switch ($Action) {
    Validate { Invoke-Native docker @composeArgs config --quiet }
    Build {
        # Each image runs its own Maven JVM; building every service at once exhausts the Docker VM.
        $buildable = @($config.services.PSObject.Properties | Where-Object { $_.Value.build } | ForEach-Object Name)
        if ($services.Count) { $buildable = @($buildable | Where-Object { $_ -in $services }) }
        $buildable = @($buildable | Where-Object { $_ -notin $skipped })
        Invoke-ComposeBatches @(Split-Batches $buildable $BuildParallel) @('build')
    }
    Up {
        $upCommand = @('up', '-d', '--wait', '--wait-timeout', '300')
        if ($services.Count -or $Scope -notin @('App', 'Full')) {
            Invoke-ComposeBatches @(,@($services)) $upCommand
        } else {
            # Starting every JVM together on a few vCPUs makes all of them miss their health deadlines.
            $core = @('eureka-server', 'api-gateway', 'admin-server')
            # postgres-test has a build section too, but the services that need it start it through depends_on.
            $rest = @($config.services.PSObject.Properties |
                Where-Object { $_.Value.build -and $_.Name -notin ($core + 'postgres-test') -and $_.Name -notin $skipped } | ForEach-Object Name)
            Invoke-ComposeBatches (@(,$core) + @(Split-Batches $rest $StartBatch)) $upCommand
        }
    }
    Status { Invoke-Native docker @composeArgs ps -a @services }
    Logs { Invoke-Native docker @composeArgs logs --tail 100 @services }
    Down {
        # All profiles, no -v: stop this project and preserve persistent data.
        Invoke-Native docker @composeArgs --profile app --profile web --profile config down
    }
}
if ($LASTEXITCODE -ne 0) { throw "Docker command failed (exit $LASTEXITCODE)." }
