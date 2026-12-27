<#
.SYNOPSIS
    Downloads the official Windows x64 libmpv-2.dll (from shinchiro/mpv-winbuild-cmake GitHub
    releases) into desktop\native\windows-x64\libmpv-2.dll so Audiobook Streamer Desktop can
    run locally (`.\gradlew.bat :desktop:run`) and bundle libmpv inside the `.msi` installer
    (`.\gradlew.bat :desktop:packageMsi`).
#>
param(
    [string]$TargetDir = (Join-Path $PSScriptRoot '..\desktop\native\windows-x64')
)

$ErrorActionPreference = 'Stop'
$resolvedTarget = [System.IO.Path]::GetFullPath($TargetDir)
New-Item -ItemType Directory -Path $resolvedTarget -Force | Out-Null
$dllDest = Join-Path $resolvedTarget 'libmpv-2.dll'

if (Test-Path $dllDest) {
    Write-Host "libmpv-2.dll already exists at: $dllDest" -ForegroundColor Green
    exit 0
}

Write-Host "Querying latest shinchiro/mpv-winbuild-cmake release..." -ForegroundColor Cyan
$headers = @{ 'User-Agent' = 'AudiobookStreamer-Build' }
$ghToken = if ($env:GITHUB_TOKEN) { $env:GITHUB_TOKEN } elseif ($env:GH_TOKEN) { $env:GH_TOKEN } else { $null }
if ($ghToken) {
    $headers['Authorization'] = "Bearer $ghToken"
}
$release = Invoke-RestMethod -Uri 'https://api.github.com/repos/shinchiro/mpv-winbuild-cmake/releases/latest' -Headers $headers
$asset = $release.assets | Where-Object { $_.name -match '^mpv-dev-x86_64-\d{8}.*\.7z$' -and $_.name -notmatch 'v3' } | Select-Object -First 1
if (-not $asset) {
    $asset = $release.assets | Where-Object { $_.name -match '^mpv-dev-x86_64.*\.7z$' } | Select-Object -First 1
}
if (-not $asset) {
    throw "Could not locate mpv-dev-x86_64*.7z asset in latest release."
}

$tmpDir = Join-Path $env:TEMP ("libmpv_dl_" + [Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $tmpDir -Force | Out-Null
$archivePath = Join-Path $tmpDir $asset.name

try {
    Write-Host "Downloading $($asset.name) ($([math]::Round($asset.size / 1MB, 1)) MB)..." -ForegroundColor Cyan
    Invoke-WebRequest -Uri $asset.browser_download_url -OutFile $archivePath -UseBasicParsing

    $sevenZipCmd = Get-Command 7z -ErrorAction SilentlyContinue
    $sevenZip = if ($sevenZipCmd) { $sevenZipCmd.Source } else { $null }
    if (-not $sevenZip -and (Test-Path 'C:\Program Files\7-Zip\7z.exe')) {
        $sevenZip = 'C:\Program Files\7-Zip\7z.exe'
    }
    $winRar = if (Test-Path 'C:\Program Files\WinRAR\WinRAR.exe') {
        'C:\Program Files\WinRAR\WinRAR.exe'
    } elseif (Test-Path 'C:\Program Files (x86)\WinRAR\WinRAR.exe') {
        'C:\Program Files (x86)\WinRAR\WinRAR.exe'
    } else {
        $null
    }
    $tarCmd = Get-Command tar -ErrorAction SilentlyContinue
    $tar = if ($tarCmd) { $tarCmd.Source } else { $null }

    if ($sevenZip) {
        & $sevenZip e $archivePath "libmpv-2.dll" "-o$resolvedTarget" -y | Out-Null
    } elseif ($winRar) {
        $targetWithSlash = $resolvedTarget.TrimEnd('\') + '\'
        & $winRar e -y $archivePath "libmpv-2.dll" $targetWithSlash | Out-Null
        if (-not (Test-Path $dllDest)) {
            & $winRar x -y $archivePath $tmpDir\ | Out-Null
            $found = Get-ChildItem -Path $tmpDir -Recurse -Filter 'libmpv-2.dll' | Select-Object -First 1
            if ($found) { Copy-Item $found.FullName -Destination $dllDest -Force }
        }
    } elseif ($tar) {
        & $tar -xf $archivePath -C $tmpDir
        $found = Get-ChildItem -Path $tmpDir -Recurse -Filter 'libmpv-2.dll' | Select-Object -First 1
        if ($found) { Copy-Item $found.FullName -Destination $dllDest -Force }
    } else {
        throw "7-Zip or WinRAR is required to extract $($asset.name). Install 7-Zip or manually extract libmpv-2.dll into $resolvedTarget"
    }

    if (-not (Test-Path $dllDest)) {
        throw "libmpv-2.dll was not found after extraction."
    }
    Write-Host "Installed libmpv-2.dll -> $dllDest ($([math]::Round((Get-Item $dllDest).Length / 1MB, 1)) MB)" -ForegroundColor Green
} finally {
    Remove-Item -Path $tmpDir -Recurse -Force -ErrorAction SilentlyContinue
}
