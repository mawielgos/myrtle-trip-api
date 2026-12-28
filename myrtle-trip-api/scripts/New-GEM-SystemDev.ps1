[CmdletBinding()]
param(
    [ValidateRange(1,65535)][int]$DbPort=5432,
    [string]$AdminUser='postgres',
    [string]$PgBin
)
$ErrorActionPreference='Stop'
$Db='gem_system_dev'
$Repo=Split-Path -Parent $PSScriptRoot
$Mvnw=Join-Path $Repo 'mvnw.cmd'
if (-not (Test-Path -LiteralPath $Mvnw -PathType Leaf)) { throw 'Extract the patch into the GEM API project (the directory containing pom.xml and mvnw.cmd).' }
if (-not $PgBin) {
    $cmd=Get-Command psql.exe -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($cmd) { $PgBin=Split-Path -Parent $cmd.Source }
    else {
        $installed=Get-ChildItem -Path "$env:ProgramFiles\PostgreSQL\*\bin\psql.exe" -File -ErrorAction SilentlyContinue |
            Sort-Object FullName -Descending | Select-Object -First 1
        if ($installed) { $PgBin=Split-Path -Parent $installed.FullName }
    }
}
if (-not $PgBin) { throw 'PostgreSQL tools not found; supply -PgBin.' }
$Psql=Join-Path $PgBin 'psql.exe'
$Create=Join-Path $PgBin 'createdb.exe'
foreach ($path in @($Psql,$Create)) {
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { throw "Missing PostgreSQL tool: $path" }
}
$Connection=@('-h','localhost','-p',"$DbPort",'-U',$AdminUser)
$ownerRows=& $Psql @Connection -X -q -t -A -v ON_ERROR_STOP=1 -d postgres -c "SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname='gem_system_dev';"
if ($LASTEXITCODE -ne 0) { throw 'Could not check local system DB.' }
$owner=($ownerRows -join '').Trim()
if ($owner -and $owner -cne 'myrtle_app') { throw 'Existing system DEV DB owner differs; no overwrite attempted.' }
if (-not $owner) {
    if ((Read-Host "Type CREATE $Db to create a new empty system DEV database") -cne "CREATE $Db") { return }
    & $Create @Connection -T template0 -O myrtle_app $Db
    if ($LASTEXITCODE -ne 0) { throw 'System database creation failed. No existing GEM database was changed.' }
} else {
    if ((Read-Host "Type BOOTSTRAP $Db to verify or resume initial registry setup") -cne "BOOTSTRAP $Db") { return }
}
$oldUrl=$env:GEM_SYSTEM_DB_URL
$oldUser=$env:GEM_SYSTEM_DB_USERNAME
$oldPassword=$env:GEM_SYSTEM_DB_PASSWORD
$pushed=$false
try {
    $env:GEM_SYSTEM_DB_URL="jdbc:postgresql://localhost:${DbPort}/$Db"
    $env:GEM_SYSTEM_DB_USERNAME='myrtle_app'
    if (-not $env:GEM_SYSTEM_DB_PASSWORD) {
        $secret=Read-Host 'Enter the normal local myrtle_app PostgreSQL password' -AsSecureString
        $ptr=[Runtime.InteropServices.Marshal]::SecureStringToBSTR($secret)
        try { $env:GEM_SYSTEM_DB_PASSWORD=[Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr) }
        finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr); $secret.Dispose() }
    }
    if (-not $env:GEM_SYSTEM_DB_PASSWORD) { throw 'A database password is required.' }
    Push-Location $Repo
    $pushed=$true
    # Uses the existing Spring Boot Maven plugin with explicit standalone main.
    # No Spring server, ordinary datasource or tenant Flyway migration is started.
    & $Mvnw '-Dgem.main.class=com.myrtletrip.system.SystemRegistryBootstrap' '-Dspring-boot.run.arguments=--bootstrap-dev' 'spring-boot:run'
    if ($LASTEXITCODE -ne 0) { throw 'System registry bootstrap did not complete. Retain the system DEV database for review; do not drop it.' }
} finally {
    if ($pushed) { Pop-Location }
    $env:GEM_SYSTEM_DB_URL=$oldUrl
    $env:GEM_SYSTEM_DB_USERNAME=$oldUser
    $env:GEM_SYSTEM_DB_PASSWORD=$oldPassword
}
