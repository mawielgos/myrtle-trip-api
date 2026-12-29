[CmdletBinding()]
param([string]$PgBin,[string]$JavaHome='C:\Program Files\Java\jdk-21.0.10')
$ErrorActionPreference='Stop'
$Root=Split-Path -Parent $PSScriptRoot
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
$dump=Join-Path $PgBin 'pg_dump.exe'
$sql=Join-Path $PSScriptRoot 'New-GEM-SystemAdminDev.sql'
$mvnw=Join-Path $Root 'mvnw.cmd'
foreach ($file in @($psql,$dump,$sql,$mvnw,(Join-Path $JavaHome 'bin\javac.exe'))) {
    if (-not (Test-Path -LiteralPath $file -PathType Leaf)) { throw "Required file missing: $file" }
}
Write-Host 'Stop Secure DEV before running. Only local gem_system_dev is targeted.'
Write-Host 'Backs up the registry, migrates V001 to V002, and provisions a restricted system registry writer.'
Write-Host 'Existing group databases, credentials, identities and assignments are unchanged.'
if ((Read-Host 'Type PROVISION GEM SYSTEM ADMIN DEV to continue') -cne 'PROVISION GEM SYSTEM ADMIN DEV') { return }
$old=@{}
foreach ($var in @('GEM_SYSTEM_DB_URL','GEM_SYSTEM_DB_USERNAME','GEM_SYSTEM_DB_PASSWORD','PGPASSWORD','JAVA_HOME','Path')) {
    $old[$var]=[Environment]::GetEnvironmentVariable($var,'Process')
}
$pushed=$false
try {
    $env:JAVA_HOME=$JavaHome
    $env:Path="$JavaHome\bin;$env:Path"
    $secret=Read-Host 'Existing myrtle_app database password (registry owner)' -AsSecureString
    $ptr=[Runtime.InteropServices.Marshal]::SecureStringToBSTR($secret)
    try { $env:GEM_SYSTEM_DB_PASSWORD=[Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr); $secret.Dispose() }
    if (-not $env:GEM_SYSTEM_DB_PASSWORD) { throw 'Registry owner password required.' }
    $env:GEM_SYSTEM_DB_URL='jdbc:postgresql://127.0.0.1:5432/gem_system_dev'
    $env:GEM_SYSTEM_DB_USERNAME='myrtle_app'
    $backupDir=Join-Path $env:USERPROFILE 'GEM-DB-Backups'
    New-Item -ItemType Directory -Path $backupDir -Force | Out-Null
    $backup=Join-Path $backupDir ("gem_system_dev-pre-v002-" + (Get-Date -Format 'yyyyMMdd-HHmmss') + '.dump')
    $env:PGPASSWORD=$env:GEM_SYSTEM_DB_PASSWORD
    & $dump -h 127.0.0.1 -p 5432 -U myrtle_app -d gem_system_dev -Fc --no-password -f $backup
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $backup -PathType Leaf) -or (Get-Item -LiteralPath $backup).Length -eq 0) {
        throw 'Registry backup failed. No migration attempted.'
    }
    [Environment]::SetEnvironmentVariable('PGPASSWORD',$old['PGPASSWORD'],'Process')
    Write-Host "Registry backup retained: $backup"
    Push-Location $Root; $pushed=$true
    & $mvnw '-Dgem.main.class=com.myrtletrip.system.SystemRegistryUpgrade' '-Dspring-boot.run.arguments=--upgrade-dev' 'spring-boot:run'
    if ($LASTEXITCODE -ne 0) { throw 'Registry upgrade stopped. Retain backup; do not change group DBs.' }
    [Environment]::SetEnvironmentVariable('GEM_SYSTEM_DB_PASSWORD',$old['GEM_SYSTEM_DB_PASSWORD'],'Process')
    Write-Host 'Enter postgres password, then choose a separate new gem_dev_registry_writer password twice.'
    & $psql -X -W -h 127.0.0.1 -p 5432 -U postgres -d gem_system_dev -v ON_ERROR_STOP=1 -f $sql
    if ($LASTEXITCODE -ne 0) { throw 'Registry migrated but writer provisioning stopped. Retain backup and send error.' }
} finally {
    if ($pushed) { Pop-Location }
    foreach ($var in $old.Keys) { [Environment]::SetEnvironmentVariable($var,$old[$var],'Process') }
}
