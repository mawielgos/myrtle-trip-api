[CmdletBinding()]
param([string]$PgBin)
$ErrorActionPreference='Stop'
if (-not $PgBin) {
    $cmd=Get-Command psql.exe -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($cmd) { $PgBin=Split-Path -Parent $cmd.Source }
    else {
        $installed=Get-ChildItem -Path "$env:ProgramFiles\PostgreSQL\*\bin\psql.exe" -File -ErrorAction SilentlyContinue |
            Sort-Object FullName -Descending | Select-Object -First 1
        if ($installed) { $PgBin=Split-Path -Parent $installed.FullName }
    }
}
if (-not $PgBin) { throw 'PostgreSQL psql not found. Supply -PgBin.' }
$psql=Join-Path $PgBin 'psql.exe'
$sql=Join-Path $PSScriptRoot 'New-GEM-SecureDevReaders.sql'
if (-not (Test-Path -LiteralPath $psql -PathType Leaf) -or -not (Test-Path -LiteralPath $sql -PathType Leaf)) {
    throw 'Missing local psql or reader SQL.'
}
Write-Host 'Stop the old Cognito harness and secure preview first.'
Write-Host 'Only gem_system_dev and myrtle_trip on 127.0.0.1:5432 are targeted.'
Write-Host 'Creates two dedicated SELECT-only local DEV login roles. Existing marked reader passwords may be reset.'
Write-Host 'No business rows, group status, migrations, PROD database, or ordinary myrtle_app credentials change.'
Write-Host 'Enter the PostgreSQL postgres password first, then choose two different new reader passwords when prompted by psql.'
if ((Read-Host 'Type PROVISION GEM DEV READERS to continue') -cne 'PROVISION GEM DEV READERS') { return }
& $psql -X -W -h 127.0.0.1 -p 5432 -U postgres -d gem_system_dev -v ON_ERROR_STOP=1 -f $sql
if ($LASTEXITCODE -ne 0) { throw 'Reader provisioning stopped. The registry reader may have committed; keep the normal databases and send the error output.' }
