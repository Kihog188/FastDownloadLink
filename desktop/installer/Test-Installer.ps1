<#
.SYNOPSIS
Installs, upgrades and removes the program on a throwaway CI machine and checks what is left.

.DESCRIPTION
It writes to and deletes the data folder of the program, so it refuses to run anywhere else.
#>
param(
    [Parameter(Mandatory)] [string] $Setup
)

$ErrorActionPreference = 'Stop'

if ($env:GITHUB_ACTIONS -ne 'true') { throw 'This test deletes the data of the program. It only runs in GitHub Actions.' }

$appDir = Join-Path $env:LOCALAPPDATA 'Programs\FastDownloadLink'
$exe = Join-Path $appDir 'FastDownloadLink.exe'
$uninstaller = Join-Path $appDir 'unins000.exe'
$shortcut = Join-Path $env:APPDATA 'Microsoft\Windows\Start Menu\Programs\FastDownloadLink.lnk'
$dataRoot = Join-Path $env:LOCALAPPDATA 'FastDownloadLink'
$mutexName = 'Global\FastDownloadLink-' + [System.Security.Principal.WindowsIdentity]::GetCurrent().User.Value
$silent = '/VERYSILENT', '/SUPPRESSMSGBOXES', '/NORESTART'

function Invoke-Program([string] $path, [string[]] $arguments) {
    $process = Start-Process -FilePath $path -ArgumentList $arguments -PassThru -Wait
    return $process.ExitCode
}

function Assert([bool] $condition, [string] $message) {
    if (-not $condition) { throw "Failed: $message" }
    Write-Host "OK: $message"
}

function Test-AppMutex {
    $mutex = $null
    if (-not [System.Threading.Mutex]::TryOpenExisting($mutexName, [ref] $mutex)) { return $false }
    $mutex.Dispose()
    return $true
}

function Wait-Until([scriptblock] $condition) {
    for ($i = 0; $i -lt 150; $i++) {
        if (& $condition) { return $true }
        Start-Sleep -Milliseconds 200
    }
    return $false
}

Assert ((Invoke-Program $Setup ($silent + '/LANG=vi')) -eq 0) 'installs'
$expected = 'FastDownloadLink.Core.dll', 'FastDownloadLink.exe', 'FastDownloadLink.exe.config', 'LICENSE', 'Newtonsoft.Json.dll', 'THIRD_PARTY_NOTICES.md'
$installed = Get-ChildItem $appDir -Force -Recurse | ForEach-Object Name | Where-Object { $_ -notlike 'unins000.*' }
Write-Host "installed: $($installed -join ', ')"
Assert (-not (Compare-Object $expected $installed)) 'installs exactly the expected files'
Assert (Test-Path $shortcut) 'has a Start Menu shortcut'

$app = Start-Process -FilePath $exe -PassThru
try {
    Assert (Wait-Until { Test-AppMutex }) 'the program starts'
    Assert ((Invoke-Program $Setup $silent) -ne 0) 'setup refuses while the program runs'
    Invoke-Program $uninstaller $silent | Out-Null
    Assert (Test-Path $exe) 'removal refuses while the program runs'
}
finally {
    if (-not $app.HasExited) {
        Stop-Process -Id $app.Id -Force
        $app.WaitForExit()
    }
}

# A downloaded file, an unfinished download of this user and one of somebody else.
$folder = Join-Path $env:RUNNER_TEMP 'Phim đã tải'
$second = Join-Path $env:RUNNER_TEMP 'second folder'
$sha = [System.Security.Cryptography.SHA256]::Create()
$hash = $sha.ComputeHash([System.Text.Encoding]::UTF8.GetBytes($dataRoot.ToUpperInvariant()))
$prefix = [System.BitConverter]::ToString($hash, 0, 4).Replace('-', '').ToLowerInvariant() + '-'
$video = Join-Path $folder 'video.mp4'
$partial = Join-Path $folder ".fastdl\${prefix}000000000000"
$leftover = Join-Path $second ".fastdl\${prefix}111111111111"
$foreign = Join-Path $second '.fastdl\ffffffff-222222222222'
foreach ($directory in $partial, $leftover, $foreign) {
    New-Item -ItemType Directory -Force $directory | Out-Null
    Set-Content (Join-Path $directory 'media.part') 'x'
}
Set-Content $video 'x'
New-Item -ItemType Directory -Force (Join-Path $dataRoot 'data'), (Join-Path $dataRoot 'tools') | Out-Null
@{
    schemaVersion   = 1
    nextId          = 2
    items           = @(@{ id = 1; downloadFolder = $folder; filePath = $video })
    leftoverFolders = @($second)
} | ConvertTo-Json -Depth 5 | Set-Content (Join-Path $dataRoot 'data\downloads.json') -Encoding utf8NoBOM

Assert ((Invoke-Program $Setup $silent) -eq 0) 'upgrades'
Assert (Test-Path (Join-Path $dataRoot 'data\downloads.json')) 'the upgrade keeps the data'
Assert (Test-Path $partial) 'the upgrade keeps unfinished downloads'

Assert ((Invoke-Program $uninstaller $silent) -eq 0) 'removes'
Assert (Wait-Until { -not (Test-Path $appDir) }) 'the program folder is gone'
Assert (-not (Test-Path $shortcut)) 'the shortcut is gone'
Assert (Wait-Until { -not (Test-Path $dataRoot) }) 'the data folder is gone'
Assert (-not (Test-Path $partial)) 'the unfinished download is gone'
Assert (-not (Test-Path $leftover)) 'the leftover in a folder without items is gone'
Assert (Test-Path $video) 'the downloaded file is kept'
Assert (Test-Path $foreign) 'the unfinished download of another user is kept'
