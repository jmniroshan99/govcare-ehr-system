#define Source "..\..\build\installer"
#define Payload Source + "\payload"
#define Client "..\..\build\windows\standalone"
#ifndef PgHome
  #define PgHome "C:\Program Files\PostgreSQL\18"
#endif

[Setup]
AppId={{D7CD497B-92BD-4EE8-B239-3AED8C877112}
AppName=GovCare EHR
AppVersion=61.0
AppVerName=GovCare EHR V61
DefaultDirName={localappdata}\Programs\GovCare EHR
DefaultGroupName=GovCare EHR
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0
DisableProgramGroupPage=yes
WizardStyle=modern
OutputDir=..\..\release\windows
OutputBaseFilename=GovCare-EHR-V61-Setup-x64
SetupIconFile=..\..\build\windows\GovCare.ico
UninstallDisplayIcon={app}\GovCare-EHR.exe
Compression=lzma2/fast
SolidCompression=yes
AppMutex=Local\GovCareEHRStandalone
Uninstallable=not Testing
CreateUninstallRegKey=not Testing
CloseApplications=no
InfoBeforeFile=INSTALL.txt

[Tasks]
Name: "desktopicon"; Description: "Create a desktop shortcut"; Check: not Testing

[Files]
Source: "{#Source}\WebView2Setup.exe"; Flags: dontcopy
Source: "{#Source}\VC_redist.x64.exe"; Flags: dontcopy
Source: "{#Client}\GovCare-EHR.exe"; DestDir: "{app}"; Flags: ignoreversion
Source: "{#Client}\WebView2-*.txt"; DestDir: "{app}"; Flags: ignoreversion
Source: "INSTALL.txt"; DestDir: "{app}"; Flags: ignoreversion
Source: "{#Payload}\server.jar"; DestDir: "{app}"; Flags: ignoreversion
Source: "{#Payload}\setup\*.sql"; DestDir: "{app}\setup"; Flags: ignoreversion
Source: "{#Payload}\java\*"; DestDir: "{app}\java"; Flags: recursesubdirs ignoreversion
Source: "{#PgHome}\bin\*"; DestDir: "{app}\postgres\bin"; Excludes: "StackBuilder.exe"; Flags: ignoreversion
Source: "{#PgHome}\lib\*"; DestDir: "{app}\postgres\lib"; Flags: recursesubdirs ignoreversion
Source: "{#PgHome}\share\*"; DestDir: "{app}\postgres\share"; Flags: recursesubdirs ignoreversion
Source: "{#PgHome}\server_license.txt"; DestDir: "{app}\postgres"; Flags: ignoreversion
Source: "{#PgHome}\commandlinetools_3rd_party_licenses.txt"; DestDir: "{app}\postgres"; Flags: ignoreversion
Source: "{#Payload}\python\*"; DestDir: "{app}\python"; Flags: recursesubdirs ignoreversion
Source: "{#Payload}\ML_Server\*.py"; DestDir: "{app}\ML_Server"; Flags: recursesubdirs ignoreversion
Source: "{#Payload}\ml-training\*"; DestDir: "{app}\ml-training"; Flags: recursesubdirs ignoreversion

[Icons]
Name: "{group}\GovCare EHR"; Filename: "{app}\GovCare-EHR.exe"; Check: not Testing
Name: "{group}\First launch and data"; Filename: "{app}\INSTALL.txt"; Check: not Testing
Name: "{autodesktop}\GovCare EHR"; Filename: "{app}\GovCare-EHR.exe"; Tasks: desktopicon; Check: not Testing

[Run]
Filename: "{app}\GovCare-EHR.exe"; Description: "Launch GovCare EHR and configure the administrator"; Flags: nowait postinstall skipifsilent

[Code]
function Testing: Boolean;
begin
  Result := ExpandConstant('{param:VerifyOnly|0}') = '1';
end;

function PrepareToInstall(var NeedsRestart: Boolean): String;
var
  ResultCode: Integer;
  WebViewKey, Version: String;
  Installed: Cardinal;
begin
  Result := '';
  if (not RegQueryDWordValue(HKLM64, 'SOFTWARE\Microsoft\VisualStudio\14.0\VC\Runtimes\x64', 'Installed', Installed)) or (Installed <> 1) then
  begin
    ExtractTemporaryFile('VC_redist.x64.exe');
    if (not Exec(ExpandConstant('{tmp}\VC_redist.x64.exe'), '/install /passive /norestart', '', SW_SHOW, ewWaitUntilTerminated, ResultCode)) or
       ((ResultCode <> 0) and (ResultCode <> 3010) and (ResultCode <> 1638)) then
    begin
      Result := 'Install the Microsoft Visual C++ x64 runtime and retry.';
      exit;
    end;
    NeedsRestart := ResultCode = 3010;
  end;
  WebViewKey := 'Software\Microsoft\EdgeUpdate\Clients\{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}';
  if (not RegQueryStringValue(HKLM32, WebViewKey, 'pv', Version)) and
     (not RegQueryStringValue(HKCU, WebViewKey, 'pv', Version)) then
  begin
    ExtractTemporaryFile('WebView2Setup.exe');
    if (not Exec(ExpandConstant('{tmp}\WebView2Setup.exe'), '/silent /install', '', SW_SHOW, ewWaitUntilTerminated, ResultCode)) or (ResultCode <> 0) then
      Result := 'WebView2 could not be installed. Connect to the internet or install Microsoft Edge WebView2, then retry.';
  end;
end;
