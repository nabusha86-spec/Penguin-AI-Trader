[Setup]
AppName=TITAN ENGINE Windows
AppVersion=1.0.0
DefaultDirName={autopf}\TitanEngine
DefaultGroupName=TITAN ENGINE
OutputDir=..\dist
OutputBaseFilename=TitanEngine-Windows-x64-Setup
Compression=lzma
SolidCompression=yes
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible

[Files]
Source: "..\dist\TitanEngineWindows.exe"; DestDir: "{app}"

[Icons]
Name: "{group}\TITAN ENGINE"; Filename: "{app}\TitanEngineWindows.exe"
Name: "{group}\Удалить TITAN ENGINE"; Filename: "{uninstallexe}"
