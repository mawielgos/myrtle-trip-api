[CmdletBinding()]
param([Parameter(Mandatory=$true)][string]$UiRoot)
$ErrorActionPreference='Stop'
$Root=Split-Path -Parent $PSScriptRoot
if (-not (Test-Path -LiteralPath (Join-Path $Root 'pom.xml') -PathType Leaf)) {
    throw 'Run from the GEM API Maven project.'
}
$UiRoot=(Resolve-Path -LiteralPath $UiRoot).Path
$build=Join-Path $UiRoot 'dist-secure'
$entry=Join-Path $build 'secure-dev.html'
$assets=Join-Path $build 'assets'
if (-not (Test-Path -LiteralPath (Join-Path $UiRoot 'package.json') -PathType Leaf) -or
    -not (Test-Path -LiteralPath $entry -PathType Leaf) -or
    -not (Test-Path -LiteralPath $assets -PathType Container)) {
    throw 'Run npm run build:secure in the GEM UI project first.'
}
if ((Get-Content -LiteralPath $entry -Raw) -notmatch '/secure/assets/') {
    throw 'This is not the secure UI build.'
}
$files=@(Get-ChildItem -LiteralPath $assets -File)
if (-not ($files | Where-Object Extension -eq '.js') -or
    @($files | Where-Object { $_.Extension -notin @('.js','.css') -or $_.Attributes -band [IO.FileAttributes]::ReparsePoint }).Count -ne 0 -or
    @(Get-ChildItem -LiteralPath $assets -Directory).Count -ne 0) {
    throw 'Unexpected secure UI assets; only generated JS and CSS are expected.'
}
$target=Join-Path $Root 'target'
$dest=Join-Path $target 'gem-secure-ui'
$destAssets=Join-Path $dest 'assets'
foreach ($path in @($target,$dest,$destAssets)) {
    if (Test-Path -LiteralPath $path) {
        $item=Get-Item -LiteralPath $path
        if (-not $item.PSIsContainer -or ($item.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
            throw 'Unexpected destination directory.'
        }
    }
    else { New-Item -ItemType Directory -Path $path | Out-Null }
}
# Do not delete the target folder or touch the normal UI/API build.
# Copy assets before the HTML entry; old immutable hashed assets may remain
# until the next normal Maven clean.
foreach ($file in $files) {
    $out=Join-Path $destAssets $file.Name
    if ((Test-Path -LiteralPath $out) -and ((Get-Item -LiteralPath $out).Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw 'Unexpected linked destination asset.'
    }
    Copy-Item -LiteralPath $file.FullName -Destination $out -Force
}
$outEntry=Join-Path $dest 'secure-dev.html'
if ((Test-Path -LiteralPath $outEntry) -and ((Get-Item -LiteralPath $outEntry).Attributes -band [IO.FileAttributes]::ReparsePoint)) {
    throw 'Unexpected linked destination entry.'
}
Copy-Item -LiteralPath $entry -Destination $outEntry -Force
Write-Host 'Secure UI installed: target/gem-secure-ui. Launch GEM Secure DEV and open http://localhost:8082/secure/'
