[CmdletBinding()]
param(
    [ValidateRange(1,65535)][int]$DbPort=5432,
    [string]$AdminUser='postgres',
    [string]$PgBin
)
$ErrorActionPreference='Stop'
$Repo=Split-Path -Parent $PSScriptRoot
$Mvnw=Join-Path $Repo 'mvnw.cmd'
if (-not (Test-Path -LiteralPath $Mvnw -PathType Leaf)) {
    throw 'Extract into the API project directory containing pom.xml and mvnw.cmd.'
}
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

# Fixed names, not configurable from application settings or user input.
$Fixtures=@(
    @{Db='gem_system_e2e_test'; Role='gem_routing_system_owner'; Key='GEM_ROUTING_SYSTEM_PASSWORD'},
    @{Db='gem_routing_a_test'; Role='gem_routing_a_owner'; Key='GEM_ROUTING_A_PASSWORD'},
    @{Db='gem_routing_b_test'; Role='gem_routing_b_owner'; Key='GEM_ROUTING_B_PASSWORD'}
)
$Connection=@('-h','127.0.0.1','-p',"$DbPort",'-U',$AdminUser,'-w')
$envKeys=@('PGPASSWORD','GEM_ROUTING_DB_PORT','GEM_ROUTING_NEW_PASSWORD') + @($Fixtures | ForEach-Object { $_.Key })
$oldEnv=@{}
foreach ($key in $envKeys) { $oldEnv[$key]=[Environment]::GetEnvironmentVariable($key,'Process') }

function Read-Scalar([string]$Sql) {
    $rows=& $Psql @Connection -X -q -t -A -v ON_ERROR_STOP=1 -d postgres -c $Sql
    if ($LASTEXITCODE -ne 0) { throw 'Local PostgreSQL preflight failed.' }
    return ($rows -join '').Trim()
}
function Invoke-AdminSql([string]$Sql) {
    $Sql | & $Psql @Connection -X -q -v ON_ERROR_STOP=1 -d postgres
    if ($LASTEXITCODE -ne 0) { throw 'Routing fixture setup failed. Retain any created fixtures for review.' }
}

Write-Host 'Standalone routing verification. Only these three synthetic test databases will be created/used:'
$Fixtures | ForEach-Object { Write-Host ("  {0} (owner {1})" -f $_.Db,$_.Role) }
Write-Host 'Existing routing fixture owner passwords will be rotated; no application DB or system DEV registry is targeted.'
Write-Host 'Do not run another routing verification concurrently.'
if ((Read-Host 'Type VERIFY GROUP ROUTING to continue') -cne 'VERIFY GROUP ROUTING') { return }

$pushed=$false
try {
    $secret=Read-Host "Enter the local PostgreSQL administrative password for $AdminUser" -AsSecureString
    $ptr=[Runtime.InteropServices.Marshal]::SecureStringToBSTR($secret)
    try { $env:PGPASSWORD=[Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr); $secret.Dispose() }
    if ((Read-Scalar "SELECT rolsuper FROM pg_roles WHERE rolname=current_user;") -ne 't') {
        throw 'A local PostgreSQL superuser is required for the dedicated test roles and databases.'
    }

    # Check ALL fixture names and roles before making any changes. Existing names must
    # belong to these dedicated owners, which must not own other DBs or have memberships.
    foreach ($fixture in $Fixtures) {
        $db=$fixture.Db; $role=$fixture.Role
        $state=Read-Scalar @"
SELECT CASE
  WHEN d.oid IS NULL AND r.oid IS NULL THEN 'NEW'
  WHEN d.oid IS NOT NULL AND r.oid IS NOT NULL AND d.datdba=r.oid
    AND r.rolcanlogin AND NOT r.rolsuper AND NOT r.rolcreatedb AND NOT r.rolcreaterole
    AND NOT r.rolreplication AND NOT r.rolbypassrls AND NOT r.rolinherit
    AND NOT EXISTS (SELECT 1 FROM pg_auth_members m WHERE m.roleid=r.oid OR m.member=r.oid)
    AND NOT EXISTS (SELECT 1 FROM pg_database x WHERE x.datdba=r.oid AND x.oid<>d.oid)
    AND NOT EXISTS (
      SELECT 1 FROM pg_shdepend s
      WHERE s.refclassid='pg_authid'::regclass AND s.refobjid=r.oid
        AND NOT (s.dbid=d.oid OR
          (s.dbid=0 AND s.classid='pg_database'::regclass AND s.objid=d.oid)))
  THEN 'REUSE'
  ELSE 'CONFLICT'
END
FROM (SELECT 1) q
LEFT JOIN pg_database d ON d.datname='$db'
LEFT JOIN pg_roles r ON r.rolname='$role';
"@
        if ($state -notin @('NEW','REUSE')) { throw "Unexpected existing database/role for $db. No fixture changes made." }
        $fixture.State=$state
    }

    foreach ($fixture in $Fixtures) {
        $db=$fixture.Db; $role=$fixture.Role
        # Unique, random, temporary fixture passwords; never pass secrets as process arguments.
        $bytes=New-Object byte[] 32
        $rng=[Security.Cryptography.RandomNumberGenerator]::Create()
        try { $rng.GetBytes($bytes); $password=[Convert]::ToBase64String($bytes) }
        finally { $rng.Dispose(); [Array]::Clear($bytes,0,$bytes.Length) }
        [Environment]::SetEnvironmentVariable($fixture.Key,$password,'Process')
        $env:GEM_ROUTING_NEW_PASSWORD=$password
        $password=$null
        try {
            if ($fixture.State -eq 'NEW') {
                Invoke-AdminSql @"
\getenv fixture_password GEM_ROUTING_NEW_PASSWORD
CREATE ROLE $role LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD :'fixture_password';
"@
                & $Create @Connection -T template0 -O $role $db
                if ($LASTEXITCODE -ne 0) { throw "Could not create $db. Retain created fixtures/roles for review." }
            } else {
                Invoke-AdminSql @"
\getenv fixture_password GEM_ROUTING_NEW_PASSWORD
ALTER ROLE $role PASSWORD :'fixture_password';
"@
            }
        } finally { Remove-Item Env:GEM_ROUTING_NEW_PASSWORD -ErrorAction SilentlyContinue }
        # PUBLIC normally has database CONNECT. Remove it only on the three explicit
        # test databases so each test owner cannot connect to either other fixture.
        Invoke-AdminSql "REVOKE ALL ON DATABASE $db FROM PUBLIC;"
    }

    # Do not pass the administrative password to Maven or Java.
    Remove-Item Env:PGPASSWORD -ErrorAction SilentlyContinue
    $env:GEM_ROUTING_DB_PORT="$DbPort"
    Push-Location $Repo
    $pushed=$true
    & $Mvnw '-Dgem.main.class=com.myrtletrip.system.routing.RoutingIsolationCheck' '-Dspring-boot.run.arguments=--verify-local-routing' 'spring-boot:run'
    if ($LASTEXITCODE -ne 0) { throw 'Routing verification failed. Retain the three fixtures; send the error output (not passwords).' }
} finally {
    if ($pushed) { Pop-Location }
    foreach ($key in $envKeys) { [Environment]::SetEnvironmentVariable($key,$oldEnv[$key],'Process') }
}
