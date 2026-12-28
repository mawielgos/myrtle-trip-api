[CmdletBinding()]
param(
    [string]$Region,
    [string]$UserPoolId,
    [string]$ClientId,
    [string]$DomainPrefix,
    [switch]$Registry
)
$ErrorActionPreference='Stop'
$Root=Split-Path -Parent $PSScriptRoot
$Mvnw=Join-Path $Root 'mvnw.cmd'
$Pom=Join-Path $PSScriptRoot 'pom.xml'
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
$oldEnv=@{}
foreach ($name in @('GEM_COGNITO_REGION','GEM_COGNITO_USER_POOL_ID','GEM_COGNITO_CLIENT_ID','GEM_COGNITO_CLIENT_SECRET','GEM_COGNITO_DOMAIN_PREFIX','GEM_AUTH_REGISTRY_PASSWORD')) {
    $oldEnv[$name]=[Environment]::GetEnvironmentVariable($name,'Process')
}
$pushed=$false
try {
    $secret=Read-Host 'Enter DEV app CLIENT SECRET (not your AWS or Cognito account password)' -AsSecureString
    $ptr=[Runtime.InteropServices.Marshal]::SecureStringToBSTR($secret)
    try { $env:GEM_COGNITO_CLIENT_SECRET=[Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr); $secret.Dispose() }
    if (-not $env:GEM_COGNITO_CLIENT_SECRET) { throw 'A DEV app client secret is required.' }

    # Clear any inherited credential unless registry mode was explicitly requested.
    $env:GEM_AUTH_REGISTRY_PASSWORD=$null
    if ($Registry) {
        $dbSecret=Read-Host 'Local myrtle_app PostgreSQL password (gem_system_dev read-only verification)' -AsSecureString
        $dbPtr=[Runtime.InteropServices.Marshal]::SecureStringToBSTR($dbSecret)
        try { $env:GEM_AUTH_REGISTRY_PASSWORD=[Runtime.InteropServices.Marshal]::PtrToStringBSTR($dbPtr) }
        finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($dbPtr); $dbSecret.Dispose() }
        if (-not $env:GEM_AUTH_REGISTRY_PASSWORD) { throw 'Registry mode requires a database password.' }
    }

    $env:GEM_COGNITO_REGION=$Region
    $env:GEM_COGNITO_USER_POOL_ID=$UserPoolId
    $env:GEM_COGNITO_CLIENT_ID=$ClientId
    $env:GEM_COGNITO_DOMAIN_PREFIX=$DomainPrefix
    Push-Location $Root
    $pushed=$true
    Write-Host 'Starting isolated auth verification: http://localhost:8082/'
    if ($Registry) { Write-Host 'Registry mode: read-only gem_system_dev at localhost:5432. No group data.' }
    else { Write-Host 'Identity probe only: no database connections.' }
    Write-Host 'Normal GEM API remains independent. Ctrl+C stops verification.'
    & $Mvnw '-f' $Pom 'spring-boot:run'
    if ($LASTEXITCODE -ne 0) { throw 'DEV auth verification did not complete.' }
} finally {
    if ($pushed) { Pop-Location }
    foreach ($name in $oldEnv.Keys) { [Environment]::SetEnvironmentVariable($name,$oldEnv[$name],'Process') }
}
