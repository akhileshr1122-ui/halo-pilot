#define V GetEnv("HALO_VERSION")
[Setup]
AppId={{B07A51C2-3D7E-4B52-A1C9-7E1D5F0B2C44}
AppName=Halo Bot
AppVersion={#V}
AppPublisher=Halo Apps
DefaultDirName={localappdata}\Programs\Halo Bot
DisableProgramGroupPage=yes
DisableDirPage=yes
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
OutputDir=..\out
OutputBaseFilename=Halo-Bot-Setup
SetupIconFile=assets\bot.ico
UninstallDisplayIcon={app}\HaloBot.exe
Compression=lzma2
SolidCompression=yes
WizardStyle=modern
CloseApplications=force
[Files]
Source: "..\pubbot\*"; DestDir: "{app}"; Excludes: "voice\*,FakeApp.exe"; Flags: recursesubdirs ignoreversion
[Icons]
Name: "{userprograms}\Halo Bot"; Filename: "{app}\HaloBot.exe"
Name: "{userdesktop}\Halo Bot"; Filename: "{app}\HaloBot.exe"
[Run]
Filename: "{app}\HaloBot.exe"; Description: "Open Halo Bot"; Flags: nowait postinstall skipifsilent
[UninstallRun]
Filename: "taskkill"; Parameters: "/f /im HaloBot.exe"; Flags: runhidden; RunOnceId: "stop"
[UninstallDelete]
Type: filesandordirs; Name: "{localappdata}\HaloBot"
