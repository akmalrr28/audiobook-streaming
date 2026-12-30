<#
.SYNOPSIS
    Compiles desktop\src\main\native\audiobook_smtc.cpp into
    desktop\native\windows-x64\audiobook_smtc.dll so Audiobook Streamer Desktop
    integrates natively with Windows 10/11 System Media Transport Controls (SMTC).

    Automatically selects MSVC (cl.exe / Visual Studio via vswhere.exe) on GitHub Actions
    or MinGW-w64 (g++.exe) when developing locally.
#>
param(
    [string]$SourceFile = (Join-Path $PSScriptRoot '..\desktop\src\main\native\audiobook_smtc.cpp'),
    [string]$TargetDir  = (Join-Path $PSScriptRoot '..\desktop\native\windows-x64')
)

$ErrorActionPreference = 'Stop'
$resolvedSrc = [System.IO.Path]::GetFullPath($SourceFile)
$resolvedTarget = [System.IO.Path]::GetFullPath($TargetDir)
if (-not (Test-Path $resolvedSrc)) {
    throw "SMTC native source not found: $resolvedSrc"
}

New-Item -ItemType Directory -Path $resolvedTarget -Force | Out-Null
$dllOut = Join-Path $resolvedTarget 'audiobook_smtc.dll'

# 1. Try MSVC cl.exe (either already on PATH or located via Visual Studio vswhere.exe)
$clCmd = Get-Command cl.exe -ErrorAction SilentlyContinue
if ($clCmd) {
    Write-Host "Building audiobook_smtc.dll with MSVC (cl.exe)..." -ForegroundColor Cyan
    $tmpObj = Join-Path $env:TEMP ("smtc_build_" + [Guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Path $tmpObj -Force | Out-Null
    $objFile = Join-Path $tmpObj 'audiobook_smtc.obj'
    try {
        & $clCmd.Source /nologo /O2 /EHsc /LD /MT /std:c++17 `
            "/Fo$objFile" "/Fe$dllOut" $resolvedSrc /link "/OUT:$dllOut" ole32.lib
        if ($LASTEXITCODE -ne 0) { throw "MSVC cl.exe failed with exit code $LASTEXITCODE" }
    } finally {
        Remove-Item -Path $tmpObj -Recurse -Force -ErrorAction SilentlyContinue
        Remove-Item -Path (Join-Path $resolvedTarget 'audiobook_smtc.exp') -Force -ErrorAction SilentlyContinue
        Remove-Item -Path (Join-Path $resolvedTarget 'audiobook_smtc.lib') -Force -ErrorAction SilentlyContinue
    }
    Write-Host "Built $dllOut ($([math]::Round((Get-Item $dllOut).Length / 1KB, 1)) KB)" -ForegroundColor Green
    exit 0
}

$vswhere = Join-Path ${env:ProgramFiles(x86)} 'Microsoft Visual Studio\Installer\vswhere.exe'
if (Test-Path $vswhere) {
    $vsPath = & $vswhere -latest -products * -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath
    if ($vsPath) {
        $vcvars = Join-Path $vsPath 'VC\Auxiliary\Build\vcvars64.bat'
        if (Test-Path $vcvars) {
            Write-Host "Building audiobook_smtc.dll with Visual Studio x64 toolchain..." -ForegroundColor Cyan
            $tmpObj = Join-Path $env:TEMP ("smtc_build_" + [Guid]::NewGuid().ToString('N'))
            New-Item -ItemType Directory -Path $tmpObj -Force | Out-Null
            $objFile = Join-Path $tmpObj 'audiobook_smtc.obj'
            $buildBat = Join-Path $tmpObj 'build.cmd'
            try {
                @(
                    "@echo off"
                    "call `"$vcvars`" >nul"
                    "if errorlevel 1 exit /b %errorlevel%"
                    "cl.exe /nologo /O2 /EHsc /LD /MT /std:c++17 /Fo`"$objFile`" /Fe`"$dllOut`" `"$resolvedSrc`" /link /OUT:`"$dllOut`" ole32.lib"
                ) | Set-Content -Path $buildBat -Encoding ASCII
                & cmd.exe /c $buildBat
                if ($LASTEXITCODE -ne 0) { throw "Visual Studio cl.exe failed with exit code $LASTEXITCODE" }
            } finally {
                Remove-Item -Path $tmpObj -Recurse -Force -ErrorAction SilentlyContinue
                Remove-Item -Path (Join-Path $resolvedTarget 'audiobook_smtc.exp') -Force -ErrorAction SilentlyContinue
                Remove-Item -Path (Join-Path $resolvedTarget 'audiobook_smtc.lib') -Force -ErrorAction SilentlyContinue
            }
            Write-Host "Built $dllOut ($([math]::Round((Get-Item $dllOut).Length / 1KB, 1)) KB)" -ForegroundColor Green
            exit 0
        }
    }
}

# 2. Fallback to MinGW-w64 g++.exe (static libgcc/libstdc++ so zero extra DLL dependencies)
$gppCmd = Get-Command g++.exe -ErrorAction SilentlyContinue
if ($gppCmd) {
    Write-Host "Building audiobook_smtc.dll with MinGW-w64 (g++.exe)..." -ForegroundColor Cyan
    & $gppCmd.Source -O2 -std=c++17 -shared -static -static-libgcc -static-libstdc++ `
        "-Wl,--kill-at" -o $dllOut $resolvedSrc -lole32
    if ($LASTEXITCODE -ne 0) { throw "g++.exe failed with exit code $LASTEXITCODE" }
    Write-Host "Built $dllOut ($([math]::Round((Get-Item $dllOut).Length / 1KB, 1)) KB)" -ForegroundColor Green
    exit 0
}

throw "No C++ compiler (Visual Studio MSVC cl.exe or MinGW-w64 g++.exe) found to build audiobook_smtc.dll."
