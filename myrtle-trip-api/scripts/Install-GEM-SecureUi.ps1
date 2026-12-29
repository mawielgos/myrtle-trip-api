# Optional built-UI verification. Not used when running Vite.
[CmdletBinding()]
param([Parameter(Mandatory=$true)][string]$UiRoot)
$ErrorActionPreference='Stop'
$entry=Join-Path (Resolve-Path -LiteralPath $UiRoot).Path 'dist\index.html'
if (-not (Test-Path -LiteralPath $entry -PathType Leaf) -or
    (Get-Content -LiteralPath $entry -Raw) -notmatch 'name="gem-runtime-ui" content="unified-v1"') {
    throw 'Run npm run build in the updated GEM UI project.'
}
Write-Host 'Common UI build ready. Installation is unnecessary. For a built preview use GEM_DEV_UI_MODE=direct.'
