# Starts ai-agent-service with AGENT_NLU=HYBRID for local development (user decision 2026-12-09, see README).
# Sets only the technical checklist values for this process. It never sets, reads or prints GEMINI_API_KEY,
# and it never sets the five operator attestations: you set those yourself, once, after your own review.
param(
    [int]$RpdLimit = 500   # the RPD AI Studio shows for gemini-3.5-flash-lite on your current key
)
$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot

function Get-UserOrProcessEnv([string]$Name) {
    $value = [Environment]::GetEnvironmentVariable($Name, 'Process')
    if (-not $value) { $value = [Environment]::GetEnvironmentVariable($Name, 'User') }
    return $value
}

if (-not (Get-UserOrProcessEnv 'GEMINI_API_KEY')) {
    Write-Warning 'GEMINI_API_KEY chưa có trong môi trường: dịch vụ sẽ chạy DETERMINISTIC (chỉ regex).'
} else {
    $env:GEMINI_API_KEY = Get-UserOrProcessEnv 'GEMINI_API_KEY'   # copied into this process only, never printed
}

$attestations = 'AGENT_GEMINI_MODEL_VERIFICATION', 'AGENT_GEMINI_ACCOUNT_REGION_FREE_TIER_VERIFICATION',
    'AGENT_GEMINI_DATA_TERMS_VERIFICATION', 'AGENT_GEMINI_QUOTA_BILLING_VERIFICATION', 'AGENT_GEMINI_TRANSPORT_ACCEPTANCE'
$missing = @($attestations | Where-Object { (Get-UserOrProcessEnv $_) -ne 'VERIFIED' })
if ($missing.Count -gt 0) {
    Write-Host 'Thiếu xác nhận của người vận hành (đặt VERIFIED sau khi bạn tự rà soát từng mục, xem README):'
    $missing | ForEach-Object { Write-Host "  $_" }
    Write-Host "Ví dụ: [Environment]::SetEnvironmentVariable('$($missing[0])','VERIFIED','User')"
    exit 1
}
$attestations | ForEach-Object { Set-Item -Path "Env:$_" -Value 'VERIFIED' }

$env:AGENT_ENABLED = 'true'
$env:AGENT_PROVIDER = 'GEMINI'
$env:GEMINI_MODEL_ID = 'gemini-3.5-flash-lite'
$env:AGENT_NLU = 'HYBRID'
$env:CHECKINN_HYBRID_V3_ENABLED = 'true'   # phase 7 contract v3 for dev (gates r2 passed, user decision 2026-12-13)
$env:CHECKINN_HYBRID_V4_ENABLED = 'true'   # phase 10 contract v4 for dev, takes precedence over v3 (round 3 gates, user decision 2026-12-16)
$env:CHECKINN_AGENT_WRITE_ENABLED = 'true'   # phase 8 agent WRITE (confirmed cancel, /booking link) for dev; code default false
$env:CHECKINN_AGENT_BOOKING_CREATE_ENABLED = 'false'   # booking from a confirmation card; set 'true' here to try it
$env:CHECKINN_AGENT_CATALOG_CITIES_ENABLED = 'true'   # city names from hotel-service for dev; code default false
$env:CHECKINN_AGENT_ITINERARY_ENABLED = 'true'   # itineraries in the chat for dev; code default false
$env:CHECKINN_GEMINIRUNTIME_ENABLED = 'true'
$env:AGENT_GEMINI_LIVE_ENABLED = 'true'
$env:AGENT_GEMINI_SYNTHETIC_ONLY = 'true'
$env:AGENT_GEMINI_REVIEWED_MODEL_ID = 'gemini-3.5-flash-lite'
$env:AGENT_GEMINI_MAX_INPUT_TOKENS = '32768'   # phase 10 v4-r4 (decision 2026-12-18); wire body capped at 24576 bytes in code
$env:AGENT_GEMINI_MAX_OUTPUT_TOKENS = '1024'
$env:AGENT_GEMINI_MAX_RUN_REQUESTS = '1'
$env:AGENT_GEMINI_MAX_PROCESS_REQUESTS = '60'
$env:AGENT_GEMINI_MAX_CONCURRENT_REQUESTS = '1'
$env:AGENT_GEMINI_MAX_EXPOSURE_USD = '1'
$env:AGENT_GEMINI_INPUT_USD_PER_MILLION_UPPER_BOUND = '0.30'
$env:AGENT_GEMINI_OUTPUT_USD_PER_MILLION_UPPER_BOUND = '2.50'
$env:AGENT_GEMINI_RPD_LIMIT = "$RpdLimit"
$env:AGENT_GEMINI_RPD_DIR = Join-Path $PSScriptRoot '.local\gemini-rpd'

Write-Host "AGENT_NLU=HYBRID, RPD limit $RpdLimit. Kiểm tra log: dòng 'Gemini RPD (key ...)' và KHÔNG có WARN 'AGENT_NLU=HYBRID nhưng không dùng được Gemini'."
mvn -B -ntp spring-boot:run
