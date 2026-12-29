[CmdletBinding()]
param(
    [string]$Region = 'us-east-2',
    [string]$UserPoolId = 'us-east-2_RMg8bc3aK',
    [string]$ClientId = '31jp05fc4aloat6rp4vqtekhh7',
    [string]$DomainPrefix = 'gem-dev-178766618462-us-east-2',
    [ValidateSet('vite','direct')][string]$UiMode = 'vite',
    [switch]$NoMfa,
    [string]$JavaHome = 'C:\Program Files\Java\jdk-21.0.10'
)
$ErrorActionPreference='Stop'
$Root=Split-Path -Parent $PSScriptRoot
$Mvnw=Join-Path $Root 'mvnw.cmd'
$Pom=Join-Path $Root 'pom.xml'
if (-not (Test-Path -LiteralPath $Mvnw -PathType Leaf) -or -not (Test-Path -LiteralPath $Pom -PathType Leaf)) {
    throw 'Extract this patch into the GEM API Maven project directory.'
}
if (-not $Region) { $Region=Read-Host 'Region (DEV CloudFormation output)' }
if (-not $UserPoolId) { $UserPoolId=Read-Host 'UserPoolId (DEV CloudFormation output)' }
if (-not $ClientId) { $ClientId=Read-Host 'AppClientId (DEV CloudFormation output)' }
if (-not $DomainPrefix) { $DomainPrefix=Read-Host 'DomainPrefix (DEV CloudFormation output)' }

if ($Region -cnotmatch '^(us|eu|ap|ca|sa|me|af|il|mx)-[a-z]+-[1-9][0-9]*$' -or
    $UserPoolId -cnotmatch "^$([regex]::Escape($Region))_[A-Za-z0-9]{1,64}$" -or
    $ClientId -cnotmatch '^[A-Za-z0-9]{10,128}$' -or
    $DomainPrefix -cnotmatch "^gem-dev-[0-9]{12}-$([regex]::Escape($Region))$") {
    throw 'Invalid DEV stack output. Use only the four exact outputs from the gem-auth-dev stack.'
}
if (-not (Test-Path -LiteralPath (Join-Path $JavaHome 'bin\javac.exe') -PathType Leaf)) {
    throw 'GEM requires a Java 21 JDK. Supply -JavaHome with the Java 21 installation directory.'
}
$oldEnv=@{}
foreach ($name in @('GEM_DEV_UI_MODE','GEM_DEV_REQUIRE_MFA','GEM_COGNITO_REGION','GEM_COGNITO_USER_POOL_ID','GEM_COGNITO_CLIENT_ID','GEM_COGNITO_CLIENT_SECRET','GEM_COGNITO_DOMAIN_PREFIX','GEM_ROUTED_REGISTRY_PASSWORD','GEM_ROUTED_GROUP_PASSWORD','GEM_ROUTED_REGISTRY_WRITER_PASSWORD','GEM_ROUTED_PARTICIPANT_PASSWORD','SPRING_PROFILES_ACTIVE','GEM_MAIL_MODE','JAVA_HOME','Path')) {
    $oldEnv[$name]=[Environment]::GetEnvironmentVariable($name,'Process')
}
$pushed=$false
try {
    $env:JAVA_HOME=$JavaHome
    $env:Path="$JavaHome\bin;$env:Path"
    $secret=Read-Host 'Enter DEV app CLIENT SECRET (not your AWS or Cognito account password)' -AsSecureString
    $ptr=[Runtime.InteropServices.Marshal]::SecureStringToBSTR($secret)
    try { $env:GEM_COGNITO_CLIENT_SECRET=[Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr); $secret.Dispose() }
    if (-not $env:GEM_COGNITO_CLIENT_SECRET) { throw 'A DEV app client secret is required.' }

    foreach ($reader in @('GEM_ROUTED_REGISTRY_PASSWORD','GEM_ROUTED_GROUP_PASSWORD','GEM_ROUTED_REGISTRY_WRITER_PASSWORD','GEM_ROUTED_PARTICIPANT_PASSWORD')) {
        $label=if ($reader -eq 'GEM_ROUTED_REGISTRY_PASSWORD') { 'gem_dev_registry_reader password' } elseif ($reader -eq 'GEM_ROUTED_GROUP_PASSWORD') { 'gem_dev_myrtle_writer password' } elseif ($reader -eq 'GEM_ROUTED_PARTICIPANT_PASSWORD') { 'gem_dev_myrtle_reader password' } else { 'gem_dev_registry_writer password' }
        $dbSecret=Read-Host $label -AsSecureString
        $dbPtr=[Runtime.InteropServices.Marshal]::SecureStringToBSTR($dbSecret)
        try { [Environment]::SetEnvironmentVariable($reader,[Runtime.InteropServices.Marshal]::PtrToStringBSTR($dbPtr),'Process') }
        finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($dbPtr); $dbSecret.Dispose() }
        if (-not [Environment]::GetEnvironmentVariable($reader,'Process')) { throw 'All DEV runtime passwords are required.' }
    }
    $env:SPRING_PROFILES_ACTIVE='gem-secure-dev'
    $env:GEM_DEV_UI_MODE=$UiMode
    $env:GEM_DEV_REQUIRE_MFA=if ($NoMfa) { 'false' } else { 'true' }
    $env:GEM_MAIL_MODE='capture'
    $env:GEM_COGNITO_REGION=$Region
    $env:GEM_COGNITO_USER_POOL_ID=$UserPoolId
    $env:GEM_COGNITO_CLIENT_ID=$ClientId
    $env:GEM_COGNITO_DOMAIN_PREFIX=$DomainPrefix
    Push-Location $Root
    $pushed=$true
    if ($UiMode -eq 'vite') {
        Write-Host 'Starting Secure DEV API on 8082. Run npm run dev in the UI project; use http://localhost:5173/'
    } else {
        Write-Host 'Starting Secure DEV built UI at http://localhost:8082/ (run npm run build in UI first).'
    }
    Write-Host 'Only dedicated local registry reader/writer and DEV group writer and participant reader are used; no PROD or startup migrations.'
    Write-Host 'Ensure the standalone auth-dev harness is stopped. Ctrl+C stops the preview.'
    & $Mvnw '-f' $Pom 'spring-boot:run'
    if ($LASTEXITCODE -ne 0) { throw 'Secure DEV preview did not complete.' }
} finally {
    if ($pushed) { Pop-Location }
    foreach ($name in $oldEnv.Keys) { [Environment]::SetEnvironmentVariable($name,$oldEnv[$name],'Process') }
}
