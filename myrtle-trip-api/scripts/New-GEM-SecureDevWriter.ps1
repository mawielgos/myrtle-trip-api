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
$sql=Join-Path $PSScriptRoot 'New-GEM-SecureDevWriter.sql'
if (-not (Test-Path -LiteralPath $psql -PathType Leaf) -or -not (Test-Path -LiteralPath $sql -PathType Leaf)) {
    throw 'Missing local psql or writer SQL.'
}
Write-Host 'Stop secure DEV before provisioning. Only myrtle_trip on 127.0.0.1:5432 is targeted.'
Write-Host 'Creates or resets the dedicated local DEV writer login. No business rows, schema version, registry or PROD changes.'
Write-Host 'Enter postgres password, then choose a new, distinct writer password twice.'
if ((Read-Host 'Type PROVISION GEM DEV WRITER to continue') -cne 'PROVISION GEM DEV WRITER') { return }
& $psql -X -W -h 127.0.0.1 -p 5432 -U postgres -d myrtle_trip -v ON_ERROR_STOP=1 -f $sql
if ($LASTEXITCODE -ne 0) { throw 'Writer provisioning stopped. Send the error output; do not change PROD.' }
