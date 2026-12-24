!include "MUI2.nsh"

!ifndef APP_VERSION
  !define APP_VERSION "0.1.0"
!endif

Name "Google Photos (GoogleUnlimited) ${APP_VERSION}"
OutFile "dist\GoogleUnlimited-Setup-x64.exe"
InstallDir "$LOCALAPPDATA\Programs\GoogleUnlimited"
InstallDirRegKey HKCU "Software\GoogleUnlimited" "InstallDir"
RequestExecutionLevel user
SetCompressor /SOLID lzma

!define MUI_ABORTWARNING
!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH

!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES

!insertmacro MUI_LANGUAGE "English"

Section "Main" SecMain
  SetOutPath "$INSTDIR"
  File "pkg-win\google-unlimited-gui.exe"
  File "pkg-win\gotohp-cli-x64.exe"
  File "README.md"

  WriteRegStr HKCU "Software\GoogleUnlimited" "InstallDir" "$INSTDIR"
  WriteUninstaller "$INSTDIR\Uninstall.exe"

  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\GoogleUnlimited" "DisplayName" "Google Photos (GoogleUnlimited)"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\GoogleUnlimited" "UninstallString" "$\"$INSTDIR\Uninstall.exe$\""
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\GoogleUnlimited" "InstallLocation" "$INSTDIR"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\GoogleUnlimited" "DisplayVersion" "${APP_VERSION}"

  CreateDirectory "$SMPROGRAMS\GoogleUnlimited"
  CreateShortcut "$SMPROGRAMS\GoogleUnlimited\Google Photos.lnk" "$INSTDIR\google-unlimited-gui.exe"
  CreateShortcut "$SMPROGRAMS\GoogleUnlimited\Uninstall.lnk" "$INSTDIR\Uninstall.exe"
  CreateShortcut "$DESKTOP\Google Photos (GoogleUnlimited).lnk" "$INSTDIR\google-unlimited-gui.exe"
SectionEnd

Section "Uninstall"
  Delete "$INSTDIR\google-unlimited-gui.exe"
  Delete "$INSTDIR\gotohp-cli-x64.exe"
  Delete "$INSTDIR\README.md"
  Delete "$INSTDIR\Uninstall.exe"
  Delete "$SMPROGRAMS\GoogleUnlimited\Google Photos.lnk"
  Delete "$SMPROGRAMS\GoogleUnlimited\Uninstall.lnk"
  RMDir "$SMPROGRAMS\GoogleUnlimited"
  Delete "$DESKTOP\Google Photos (GoogleUnlimited).lnk"
  RMDir "$INSTDIR"
  DeleteRegKey HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\GoogleUnlimited"
  DeleteRegKey HKCU "Software\GoogleUnlimited"
SectionEnd
