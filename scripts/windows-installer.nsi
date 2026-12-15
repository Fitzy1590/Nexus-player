Unicode true
!include "MUI2.nsh"
!include "x64.nsh"
!define APP "Nexus Player"
!define VER "0.1.13"
!ifndef SRC ; CI passes -DSRC=<absolute staged folder>
  !define SRC "..\nexus-player-windows-0.1.13"
!endif
Name "${APP} ${VER}"
!ifndef OUTFILE ; CI passes -DOUTFILE=<absolute path>
  !define OUTFILE "..\Nexus-Player-Setup-${VER}.exe"
!endif
OutFile "${OUTFILE}"
InstallDir "$PROGRAMFILES64\${APP}"
InstallDirRegKey HKLM "Software\NexusPlayer" "InstallDir"
RequestExecutionLevel admin
SetCompressor /SOLID lzma
VIProductVersion "0.1.13.0"
VIAddVersionKey "ProductName" "${APP}"
VIAddVersionKey "FileVersion" "${VER}"
VIAddVersionKey "LegalCopyright" "GPL-3.0-or-later"
VIAddVersionKey "FileDescription" "${APP} installer"
!define MUI_FINISHPAGE_RUN ""
!define MUI_FINISHPAGE_RUN_FUNCTION LaunchUnelevated
!insertmacro MUI_PAGE_LICENSE "${SRC}\LICENSE"
!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "English"

; The installer runs elevated; start the app through explorer so it runs as the normal user (an elevated window cannot be moved by FancyZones).
Function LaunchUnelevated
  Exec '"$WINDIR\explorer.exe" "$INSTDIR\nexus-player.exe"'
FunctionEnd

Function .onInit
  ${IfNot} ${RunningX64}
    MessageBox MB_OK|MB_ICONSTOP "${APP} needs 64-bit Windows."
    Abort
  ${EndIf}
  SetRegView 64
  ReadRegStr $0 HKLM "SOFTWARE\WOW6432Node\Microsoft\EdgeUpdate\Clients\{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}" "pv"
  ${If} $0 == ""
    ReadRegStr $0 HKCU "Software\Microsoft\EdgeUpdate\Clients\{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}" "pv"
  ${EndIf}
  ${If} $0 == ""
    MessageBox MB_YESNO|MB_ICONEXCLAMATION "The Microsoft Edge WebView2 Runtime was not found; ${APP} will not start without it.$\r$\n$\r$\nOpen the download page now? (Install continues either way.)" /SD IDNO IDNO +2
    ExecShell "open" "https://developer.microsoft.com/microsoft-edge/webview2/"
  ${EndIf}
FunctionEnd

Section "Install"
  SetRegView 64
  SetOutPath "$INSTDIR"
  File "${SRC}\nexus-player.exe"
  File "${SRC}\libmpv-2.dll"
  File "${SRC}\WebView2Loader.dll"
  File "${SRC}\README.txt"
  File "${SRC}\LICENSE"
  File "${SRC}\THIRD_PARTY_LICENSES.md"
  File "${SRC}\WEBVIEW2_LICENSE.txt"
  File "${SRC}\WINDOWS_TEST.md"
  File "${SRC}\SHA256SUMS.txt"
  WriteUninstaller "$INSTDIR\Uninstall.exe"
  CreateDirectory "$SMPROGRAMS\${APP}"
  CreateShortcut "$SMPROGRAMS\${APP}\${APP}.lnk" "$INSTDIR\nexus-player.exe"
  CreateShortcut "$SMPROGRAMS\${APP}\${APP} (overlay video, experimental).lnk" "$INSTDIR\nexus-player.exe" "--overlay-video"
  CreateShortcut "$SMPROGRAMS\${APP}\Uninstall ${APP}.lnk" "$INSTDIR\Uninstall.exe"
  WriteRegStr HKLM "Software\NexusPlayer" "InstallDir" "$INSTDIR"
  WriteRegStr HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\NexusPlayer" "DisplayName" "${APP}"
  WriteRegStr HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\NexusPlayer" "DisplayVersion" "${VER}"
  WriteRegStr HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\NexusPlayer" "Publisher" "Nexus Player"
  WriteRegStr HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\NexusPlayer" "UninstallString" '"$INSTDIR\Uninstall.exe"'
  WriteRegStr HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\NexusPlayer" "DisplayIcon" "$INSTDIR\nexus-player.exe"
  WriteRegDWORD HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\NexusPlayer" "NoModify" 1
  WriteRegDWORD HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\NexusPlayer" "NoRepair" 1
SectionEnd

Section "Uninstall"
  SetRegView 64
  Delete "$INSTDIR\nexus-player.exe"
  Delete "$INSTDIR\libmpv-2.dll"
  Delete "$INSTDIR\WebView2Loader.dll"
  Delete "$INSTDIR\README.txt"
  Delete "$INSTDIR\LICENSE"
  Delete "$INSTDIR\THIRD_PARTY_LICENSES.md"
  Delete "$INSTDIR\WEBVIEW2_LICENSE.txt"
  Delete "$INSTDIR\WINDOWS_TEST.md"
  Delete "$INSTDIR\SHA256SUMS.txt"
  Delete "$INSTDIR\Uninstall.exe"
  RMDir "$INSTDIR"
  Delete "$SMPROGRAMS\${APP}\*.lnk"
  RMDir "$SMPROGRAMS\${APP}"
  DeleteRegKey HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\NexusPlayer"
  DeleteRegKey HKLM "Software\NexusPlayer"
  ; user data (settings, hotkeys, downloads cache, diagnostics) in %APPDATA%/%LOCALAPPDATA%\com.fitzy.nexusplayer is left in place
SectionEnd
