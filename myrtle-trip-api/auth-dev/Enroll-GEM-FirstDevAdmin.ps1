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
$sql=Join-Path $PSScriptRoot 'Enroll-GEM-FirstDevAdmin.sql'
if (-not (Test-Path -LiteralPath $psql) -or -not (Test-Path -LiteralPath $sql)) {
    throw 'Missing local psql or enrollment SQL.'
}
Write-Host 'Targets ONLY gem_system_dev at localhost:5432 as myrtle_app.'
Write-Host 'Run only after live /api/auth/session reports mfaEvidence: VERIFIED for your own DEV identity.'
Write-Host 'This adds the initial System Administrator and a Myrtle Beach Commissioner assignment.'
Write-Host 'Myrtle Beach stays PROVISIONING. No group databases will be accessed.'
if ((Read-Host 'Type ENROLL FIRST DEV ADMIN to continue') -cne 'ENROLL FIRST DEV ADMIN') { return }
& $psql -X -W -h 127.0.0.1 -p 5432 -U myrtle_app -d gem_system_dev -v ON_ERROR_STOP=1 -f $sql
if ($LASTEXITCODE -ne 0) { throw 'Enrollment stopped. Do not rerun with different identity values or edit the DB manually.' }
