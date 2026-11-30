$ErrorActionPreference = 'Stop'
$target = Join-Path $PSScriptRoot '..\.env'

if (-not (Test-Path -LiteralPath $target)) {
    throw 'Run scripts/setup-env.ps1 first.'
}

$required = @(
    'MYSQL_ROOT_PASSWORD',
    'DB_PASSWORD',
    'INGESTION_API_KEY',
    'OPERATOR_ONCALL_01_TOKEN',
    'OPERATOR_ONCALL_02_TOKEN',
    'MYSQL_PORT'
)
$values = @{}

foreach ($line in Get-Content -Encoding UTF8 -LiteralPath $target) {
    if ($line -match '^([A-Z0-9_]+)=(.*)$' -and $required -contains $Matches[1]) {
        $name = $Matches[1]
        if ($values.ContainsKey($name)) {
            throw "Duplicate setting: $name"
        }
        $values[$name] = $Matches[2]
    }
}

foreach ($name in $required) {
    if ([string]::IsNullOrWhiteSpace($values[$name])) {
        throw "Missing setting: $name"
    }
}

$port = 0
if (-not [int]::TryParse($values['MYSQL_PORT'], [ref]$port) -or
    $port -lt 1 -or $port -gt 65535) {
    throw 'MYSQL_PORT must be between 1 and 65535.'
}

foreach ($name in $required) {
    [Environment]::SetEnvironmentVariable($name, $values[$name], 'Process')
}

$env:INCIDENT_TEST_DB_PORT = $values['MYSQL_PORT']
$env:SPRING_DATASOURCE_URL = "jdbc:mysql://127.0.0.1:$port/incident_desk"

Write-Output 'Loaded project environment without printing secrets.'