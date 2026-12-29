[CmdletBinding()]
param([ValidateRange(1,8)][int]$Slot=1,[string]$PgBin,[string]$JavaHome='C:\Program Files\Java\jdk-21.0.10')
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
$mvnw=Join-Path $Root 'mvnw.cmd'
foreach ($file in @($psql,$mvnw,(Join-Path $JavaHome 'bin\javac.exe'))) {
    if (-not (Test-Path -LiteralPath $file -PathType Leaf)) { throw "Required file missing: $file" }
}
$db="gem_dev_group_$Slot"
$owner="${db}_owner"
$writer="${db}_writer"
$reader="${db}_reader"
$id="e8000000-0000-4000-8000-00000000000$Slot"
$ref="gem-dev-slot-$Slot"
Write-Host "Stop Secure DEV. Prepares NEW blank database $db with dedicated owner/writer/reader roles."
Write-Host 'Only new slot objects and an INSERT-column grant in gem_system_dev are changed.'
Write-Host 'Refuses existing database or role names, never drops or overwrites anything.'
Write-Host 'Existing Myrtle Beach DEV/PROD and old fixture databases are not targeted.'
if ((Read-Host "Type PREPARE GEM DEV SLOT $Slot to continue") -cne "PREPARE GEM DEV SLOT $Slot") { return }
$old=@{}
foreach ($key in @('PGPASSWORD','GEM_SLOT_BOOTSTRAP_PASSWORD','JAVA_HOME','Path')) {
    $old[$key]=[Environment]::GetEnvironmentVariable($key,'Process')
}
$admin=$null; $pushed=$false
function Invoke-Sql([string]$Database,[string]$Sql) {
    $temp=[IO.Path]::GetTempFileName()
    try {
        [IO.File]::WriteAllText($temp,$Sql,[Text.UTF8Encoding]::new($false))
        & $psql -X -w -h 127.0.0.1 -p 5432 -U postgres -d $Database -v ON_ERROR_STOP=1 -f $temp
        if ($LASTEXITCODE -ne 0) { throw "Slot setup stopped in $Database. Retain partial objects for review; do not rerun or drop them." }
    } finally { Remove-Item -LiteralPath $temp -Force }
}
try {
    $env:JAVA_HOME=$JavaHome
    $env:Path="$JavaHome\bin;$env:Path"
    $secret=Read-Host 'Enter local PostgreSQL administrative password for postgres' -AsSecureString
    $ptr=[Runtime.InteropServices.Marshal]::SecureStringToBSTR($secret)
    try { $admin=[Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr); $secret.Dispose() }
    if (-not $admin) { throw 'Administrative password required.' }
    $env:PGPASSWORD=$admin
    Invoke-Sql 'gem_system_dev' @"
DO `$`$
BEGIN
    IF current_database()<>'gem_system_dev' OR current_user<>'postgres'
       OR to_regclass('public.trip') IS NOT NULL
       OR (SELECT version FROM public.flyway_system_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1) IS DISTINCT FROM '002'
       OR EXISTS(SELECT 1 FROM public.gem_group WHERE group_id='$id'::uuid OR connection_ref='$ref' OR expected_database_name='$db')
       OR NOT EXISTS (SELECT 1 FROM pg_roles r WHERE rolname='gem_dev_registry_writer'
            AND shobj_description(r.oid,'pg_authid')='GEM local secure DEV registry writer'
            AND NOT (r.rolsuper OR r.rolcreatedb OR r.rolcreaterole OR r.rolreplication OR r.rolbypassrls)
            AND NOT EXISTS (SELECT 1 FROM pg_auth_members WHERE member=r.oid))
    THEN RAISE EXCEPTION 'Unexpected DEV registry or slot already claimed'; END IF;
END `$`$;
"@
    # Owner's unique temporary password is never printed or supplied on a command line.
    $env:GEM_SLOT_BOOTSTRAP_PASSWORD=([Guid]::NewGuid().ToString('N')+[Guid]::NewGuid().ToString('N'))
    Invoke-Sql 'postgres' @"
DO `$`$
BEGIN
    IF current_database()<>'postgres' OR current_user<>'postgres'
        OR EXISTS(SELECT 1 FROM pg_database WHERE datname='$db')
        OR EXISTS(SELECT 1 FROM pg_roles WHERE rolname IN ('$owner','$writer','$reader'))
    THEN RAISE EXCEPTION 'Slot database or role already exists; nothing will be reused'; END IF;
END `$`$;
BEGIN;
\getenv owner_password GEM_SLOT_BOOTSTRAP_PASSWORD
CREATE ROLE $owner LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD :'owner_password';
COMMENT ON ROLE $owner IS 'GEM local secure DEV slot owner';
CREATE ROLE $writer LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS;
COMMENT ON ROLE $writer IS 'GEM local secure DEV group writer';
\password $writer
CREATE ROLE $reader LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS;
COMMENT ON ROLE $reader IS 'GEM local secure DEV group reader';
\password $reader
COMMIT;
CREATE DATABASE $db OWNER $owner TEMPLATE template0;
REVOKE ALL ON DATABASE $db FROM PUBLIC;
"@
    # Only the dedicated new slot owner is available to the Java migration helper.
    Remove-Item Env:PGPASSWORD -ErrorAction SilentlyContinue
    Push-Location $Root; $pushed=$true
    & $mvnw '-Dgem.main.class=com.myrtletrip.system.routing.DevSlotBootstrap' "-Dspring-boot.run.arguments=--new-dev-slot $Slot" 'spring-boot:run'
    if ($LASTEXITCODE -ne 0) { throw 'Slot migration stopped. Keep new slot objects for review.' }
    Remove-Item Env:GEM_SLOT_BOOTSTRAP_PASSWORD -ErrorAction SilentlyContinue
    $env:PGPASSWORD=$admin
    Invoke-Sql $db @"
BEGIN;
DO `$`$
BEGIN
    IF current_database()<>'$db'
        OR (SELECT count(*) FROM public.gem_group_identity)<>1
        OR NOT EXISTS(SELECT 1 FROM public.gem_group_identity WHERE group_id='$id'::uuid)
        OR (SELECT version FROM public.flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1) IS DISTINCT FROM '011'
        OR (SELECT count(*) FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace
            WHERE n.nspname='public' AND t.relkind='r' AND relname NOT IN ('gem_group_identity','flyway_schema_history'))<>39
    THEN RAISE EXCEPTION 'Unexpected new slot schema'; END IF;
END `$`$;
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT CONNECT ON DATABASE $db TO $writer, $reader;
GRANT USAGE ON SCHEMA public TO $writer, $reader;
GRANT SELECT ON ALL TABLES IN SCHEMA public TO $reader;
GRANT SELECT ON public.gem_group_identity, public.flyway_schema_history TO $writer;
SELECT format('GRANT SELECT,INSERT,UPDATE,DELETE ON TABLE public.%I TO %I',relname,'$writer')
FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace
WHERE n.nspname='public' AND t.relkind='r' AND relname NOT IN ('gem_group_identity','flyway_schema_history')
\gexec
GRANT USAGE ON ALL SEQUENCES IN SCHEMA public TO $writer;
ALTER ROLE $owner NOLOGIN PASSWORD NULL;
COMMIT;
"@
    Invoke-Sql 'gem_system_dev' @"
BEGIN;
GRANT INSERT (connection_ref,expected_database_name) ON public.gem_group TO gem_dev_registry_writer;
COMMIT;
"@
    Write-Host "DEV SLOT READY: $db | V011 | $id"
    Write-Host "Add $Slot to GEM_DEV_GROUP_SLOTS in the Secure DEV STS launch configuration."
    Write-Host "Set GEM_DEV_SLOT_${Slot}_WRITER_PASSWORD and GEM_DEV_SLOT_${Slot}_READER_PASSWORD to the two passwords you selected."
    Write-Host 'No group registry rows or existing business databases changed.'
} finally {
    $admin=$null
    if ($pushed) { Pop-Location }
    foreach ($key in $old.Keys) { [Environment]::SetEnvironmentVariable($key,$old[$key],'Process') }
}
