; Per-user installer. Needs Inno Setup 6.3 or later and three defines on the ISCC command line:
;   /DAppVersion=x.y.z       version of the program
;   /DSourceDir=<folder>     files to install
;   /DVietnameseIsl=<file>   Vietnamese.isl from the Inno Setup repository

#ifndef AppVersion
  #error AppVersion is not defined
#endif
#ifndef SourceDir
  #error SourceDir is not defined
#endif
#ifndef VietnameseIsl
  #error VietnameseIsl is not defined
#endif

#define AppName "FastDownloadLink"
#define AppExe "FastDownloadLink.exe"

[Setup]
; Never change: it identifies the installation that an upgrade replaces.
AppId={{6F1C9B2E-4A7D-4E53-9C1B-8D2A5E7F3B90}
AppName={#AppName}
AppVersion={#AppVersion}
AppVerName={#AppName} {#AppVersion}
AppPublisher={#AppName}
AppPublisherURL=https://github.com/Kihog188/FastDownloadLink
VersionInfoVersion={#AppVersion}
PrivilegesRequired=lowest
DefaultDirName={autopf}\{#AppName}
DisableDirPage=yes
DisableProgramGroupPage=yes
ShowLanguageDialog=auto
MinVersion=10.0.18362
ArchitecturesAllowed=x64os
ArchitecturesInstallIn64BitMode=x64os
; The program is asked for in [Code], for installing and for removing alike.
CloseApplications=no
OutputDir=Output
OutputBaseFilename={#AppName}-{#AppVersion}-windows-x64-setup
SetupIconFile=..\src\FastDownloadLink.App\Assets\FastDownloadLink.ico
UninstallDisplayIcon={app}\{#AppExe}
UninstallDisplayName={#AppName}
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern

[Languages]
Name: "en"; MessagesFile: "compiler:Default.isl"
Name: "vi"; MessagesFile: "compiler:Default.isl,{#VietnameseIsl}"

[Messages]
en.ConfirmUninstall=Remove %1 with its settings and download list? Downloaded files are kept.
vi.ConfirmUninstall=Gỡ %1 cùng cài đặt và danh sách tải? File đã tải được giữ lại.

[CustomMessages]
en.CloseApp=FastDownloadLink is running. Close it, then click Retry.
vi.CloseApp=FastDownloadLink đang chạy. Đóng app rồi bấm Thử lại.
en.AppStillRunning=FastDownloadLink is still running.
vi.AppStillRunning=FastDownloadLink vẫn đang chạy.
en.NeedDotNet=FastDownloadLink needs .NET Framework 4.8.
vi.NeedDotNet=FastDownloadLink cần .NET Framework 4.8.

[Files]
Source: "{#SourceDir}\*"; DestDir: "{app}"; Flags: ignoreversion

[Icons]
Name: "{autoprograms}\{#AppName}"; Filename: "{app}\{#AppExe}"

[Run]
Filename: "{app}\{#AppExe}"; Description: "{cm:LaunchProgram,{#AppName}}"; Flags: nowait postinstall skipifsilent

[Code]
// The program holds one mutex per Windows user, named after the user's SID. Only the mutex of the current user can be
// opened, so trying the SID of every loaded profile finds exactly that one.
function AppIsRunning: Boolean;
var
  Sids: TArrayOfString;
  I: Integer;
begin
  Result := False;
  if not RegGetSubkeyNames(HKEY_USERS, '', Sids) then
    exit;
  for I := 0 to GetArrayLength(Sids) - 1 do
    if CheckForMutexes('Global\FastDownloadLink-' + Sids[I]) then
    begin
      Result := True;
      exit;
    end;
end;

// The program is never ended from here: it asks before it stops running downloads.
function WaitForAppClosed: Boolean;
begin
  Result := True;
  while AppIsRunning do
    if SuppressibleMsgBox(CustomMessage('CloseApp'), mbError, MB_RETRYCANCEL, IDCANCEL) <> IDRETRY then
    begin
      Result := False;
      exit;
    end;
end;

function InitializeSetup: Boolean;
begin
  Result := IsDotNetInstalled(net48, 0);
  if not Result then
    SuppressibleMsgBox(CustomMessage('NeedDotNet'), mbCriticalError, MB_OK, IDOK);
end;

function PrepareToInstall(var NeedsRestart: Boolean): String;
begin
  Result := '';
  if not WaitForAppClosed then
    Result := CustomMessage('AppStillRunning');
end;

function InitializeUninstall: Boolean;
begin
  Result := WaitForAppClosed;
end;

// Unfinished downloads lie in "<download folder>\.fastdl\<prefix><12 characters>". The prefix is derived from the data
// folder, so folders of another Windows user who downloads to the same place are left alone.
procedure DeletePartialFiles(const DownloadFolder, Prefix: String);
var
  Root: String;
  Found: TFindRec;
begin
  Root := AddBackslash(DownloadFolder) + '.fastdl';
  if not DirExists(Root) then
    exit;
  if FindFirst(AddBackslash(Root) + Prefix + '*', Found) then
  try
    repeat
      if Found.Attributes and FILE_ATTRIBUTE_DIRECTORY <> 0 then
        DelTree(AddBackslash(Root) + Found.Name, True, True, True);
    until not FindNext(Found);
  finally
    FindClose(Found);
  end;
  RemoveDir(Root);
end;

// Every text value of the saved list that is a full path is a possible download folder. A value that is not one has no
// ".fastdl" folder below it and is passed over.
procedure DeletePartialFilesListedIn(const ListFile, Prefix: String);
var
  Lines: TArrayOfString;
  Value: String;
  I, Start: Integer;
begin
  if not FileExists(ListFile) then
    exit;
  if not LoadStringsFromFile(ListFile, Lines) then
    exit;
  for I := 0 to GetArrayLength(Lines) - 1 do
  begin
    Value := Trim(Lines[I]);
    if (Length(Value) > 0) and (Value[Length(Value)] = ',') then
      Delete(Value, Length(Value), 1);
    if (Length(Value) < 2) or (Value[Length(Value)] <> '"') then
      continue;
    Delete(Value, Length(Value), 1);

    // Either "name": "value" or a value on its own inside a list.
    Start := Pos('": "', Value);
    if Start > 0 then
      Delete(Value, 1, Start + 3)
    else if Value[1] = '"' then
      Delete(Value, 1, 1)
    else
      continue;

    StringChangeEx(Value, '\\', '\', True);
    if (Pos(':\', Value) = 2) or (Pos('\\', Value) = 1) then
      DeletePartialFiles(Value, Prefix);
  end;
end;

// Removes what the program made for itself. Downloaded files are never touched.
procedure DeleteAppData;
var
  Root, List, Prefix: String;
begin
  Root := ExpandConstant('{localappdata}\{#AppName}');
  if not DirExists(Root) then
    exit;
  Prefix := Copy(GetSHA256OfString(Utf8Encode(AnsiUpperCase(Root))), 1, 8) + '-';
  List := Root + '\data\downloads.json';
  DeletePartialFilesListedIn(List, Prefix);
  DeletePartialFilesListedIn(List + '.bak', Prefix);
  DelTree(Root + '\tools', True, True, True);
  DelTree(Root + '\data', True, True, True);
  RemoveDir(Root);
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
begin
  if CurUninstallStep = usPostUninstall then
    DeleteAppData;
end;
