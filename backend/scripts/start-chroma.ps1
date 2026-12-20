param(
    [string]$Chroma = 'D:\rag_project\jianshen-rag\.venv\Scripts\chroma.exe',
    [int]$Port = 8001
)

$ErrorActionPreference = 'Stop'
if (-not (Test-Path -LiteralPath $Chroma -PathType Leaf)) {
    throw 'Chroma CLI not found. Specify -Chroma with the full path to chroma.exe.'
}

$backend = Split-Path -Parent $PSScriptRoot
$directory = Join-Path $backend 'data\chroma'
$env:ANONYMIZED_TELEMETRY = 'false'
& $Chroma run --host 127.0.0.1 --port $Port --path $directory
exit $LASTEXITCODE
