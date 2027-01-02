[CmdletBinding()]
param(
    [ValidateSet("Release", "Debug")]
    [string]$Configuration = "Release"
)

$ErrorActionPreference = "Stop"
$Project = Join-Path $PSScriptRoot "TitanEngine.Windows/TitanEngine.Windows.csproj"
dotnet publish $Project -c $Configuration -r win-x64 --self-contained true `
  -p:EnableSourceControlManagerQueries=false -p:PublishRepositoryUrl=false

$PublishDir = Join-Path $PSScriptRoot "TitanEngine.Windows/bin/$Configuration/net8.0-windows10.0.17763.0/win-x64/publish"
$DistDir = Join-Path $PSScriptRoot "dist"
New-Item -ItemType Directory -Force $DistDir | Out-Null
Copy-Item (Join-Path $PublishDir "TitanEngineWindows.exe") `
  (Join-Path $DistDir "TitanEngine-Windows-x64-Portable.exe") -Force

$ExtensionSource = Join-Path $PSScriptRoot "../browser-extension"
$ExtensionArchive = Join-Path $DistDir "TitanEngine-BINODEX-Extension.zip"
Compress-Archive -Path (Join-Path $ExtensionSource "*") -DestinationPath $ExtensionArchive -Force
