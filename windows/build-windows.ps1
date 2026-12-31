[CmdletBinding()]
param(
    [ValidateSet("Release", "Debug")]
    [string]$Configuration = "Release"
)

$ErrorActionPreference = "Stop"
$Project = Join-Path $PSScriptRoot "TitanEngine.Windows/TitanEngine.Windows.csproj"
dotnet publish $Project -c $Configuration -r win-x64 --self-contained true
