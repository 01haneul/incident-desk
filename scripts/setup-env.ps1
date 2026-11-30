$ErrorActionPreference = 'Stop'
$target = Join-Path $PSScriptRoot '..\.env'

# Linux 컨테이너에서 실행할 파일을 UTF-8과 LF 줄바꿈으로 맞춘다.
$utf8 = [System.Text.UTF8Encoding]::new($false)
foreach ($relativePath in @(
    '..\infrastructure\mysql\00-bootstrap.sh',
    '..\infrastructure\mysql\healthcheck.sh'
)) {
    $scriptPath = Join-Path $PSScriptRoot $relativePath
    if (-not (Test-Path -LiteralPath $scriptPath -PathType Leaf)) {
        throw "Missing required file: $relativePath"
    }
    $content = [System.IO.File]::ReadAllText($scriptPath)
    $normalized = $content.Replace("`r`n", "`n").Replace("`r", "`n")
    [System.IO.File]::WriteAllText($scriptPath, $normalized, $utf8)
}

if (Test-Path -LiteralPath $target) {
    Write-Output '.env already exists; existing values were preserved.'
    return
}

$random = [System.Security.Cryptography.RandomNumberGenerator]::Create()
try {
    $lines = foreach ($name in @(
        'MYSQL_ROOT_PASSWORD',
        'DB_PASSWORD',
        'INGESTION_API_KEY',
        'OPERATOR_ONCALL_01_TOKEN',
        'OPERATOR_ONCALL_02_TOKEN'
    )) {
        $bytes = New-Object byte[] 32
        $random.GetBytes($bytes)
        $hex = [BitConverter]::ToString($bytes).Replace('-', '').ToLowerInvariant()
        "$name=$hex"
    }
    $lines += 'MYSQL_PORT=3307'

    $stream = [System.IO.File]::Open($target, [System.IO.FileMode]::CreateNew)
    try {
        $writer = [System.IO.StreamWriter]::new(
            $stream, [System.Text.UTF8Encoding]::new($false))
        try {
            $writer.Write(($lines -join "`n") + "`n")
        } finally {
            $writer.Dispose()
        }
    } finally {
        $stream.Dispose()
    }
} finally {
    $random.Dispose()
}

Write-Output 'Created .env with random secrets.'