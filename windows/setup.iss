#define V GetEnv("HALO_VERSION")
[Setup]
AppId={{6C1B7F0E-5B0A-4E0B-9C7E-6B1C0A4F7A11}
AppName=Halo Pilot
AppVersion={#V}
AppPublisher=Halo Apps
DefaultDirName={localappdata}\Programs\Halo Pilot
DisableProgramGroupPage=yes
DisableDirPage=yes
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
OutputDir=..\out
OutputBaseFilename=Halo-Pilot-Setup
SetupIconFile=assets\halo.ico
UninstallDisplayIcon={app}\HaloPilot.exe
Compression=lzma2
SolidCompression=yes
WizardStyle=modern
CloseApplications=force
[Files]
Source: "..\pub\*"; DestDir: "{app}"; Excludes: "voice\*,FakeApp.exe"; Flags: recursesubdirs ignoreversion
[Icons]
Name: "{userprograms}\Halo Pilot"; Filename: "{app}\HaloPilot.exe"
Name: "{userdesktop}\Halo Pilot"; Filename: "{app}\HaloPilot.exe"
[Run]
Filename: "{app}\HaloPilot.exe"; Description: "Open Halo Pilot"; Flags: nowait postinstall skipifsilent
[UninstallRun]
Filename: "taskkill"; Parameters: "/f /im HaloPilot.exe"; Flags: runhidden; RunOnceId: "stop"
[UninstallDelete]
Type: filesandordirs; Name: "{localappdata}\HaloPilot"
