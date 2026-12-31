!include "MUI2.nsh"

Name "TITAN ENGINE Windows"
OutFile "..\dist\TitanEngine-Windows-x64-Setup.exe"
InstallDir "$PROGRAMFILES64\TITAN ENGINE"
RequestExecutionLevel admin

!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_LANGUAGE "Russian"

Section "TITAN ENGINE"
  SetOutPath "$INSTDIR"
  File "..\dist\TitanEngineWindows.exe"
  CreateDirectory "$SMPROGRAMS\TITAN ENGINE"
  CreateShortCut "$SMPROGRAMS\TITAN ENGINE\TITAN ENGINE.lnk" "$INSTDIR\TitanEngineWindows.exe"
  CreateShortCut "$DESKTOP\TITAN ENGINE.lnk" "$INSTDIR\TitanEngineWindows.exe"
  WriteUninstaller "$INSTDIR\Uninstall.exe"
SectionEnd

Section "Uninstall"
  Delete "$INSTDIR\TitanEngineWindows.exe"
  Delete "$INSTDIR\Uninstall.exe"
  Delete "$SMPROGRAMS\TITAN ENGINE\TITAN ENGINE.lnk"
  Delete "$DESKTOP\TITAN ENGINE.lnk"
  RMDir "$SMPROGRAMS\TITAN ENGINE"
  RMDir "$INSTDIR"
SectionEnd
