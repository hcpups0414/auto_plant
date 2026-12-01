<#
.SYNOPSIS
  編譯植物燈 Android App。

.EXAMPLE
  .\build.ps1                 # 編譯 debug APK
  .\build.ps1 -Release        # 編譯 release APK（用 debug 金鑰簽）
  .\build.ps1 -Install        # 編譯並安裝到 USB 接著的手機
  .\build.ps1 -Clean -Release # 先清掉再編譯
  .\build.ps1 -Lint           # 另外跑 Android lint

  執行原則擋住時：powershell -ExecutionPolicy Bypass -File .\build.ps1
#>
[CmdletBinding()]
param(
    [switch]$Release,
    [switch]$Install,
    [switch]$Clean,
    [switch]$Lint
)

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$variant = if ($Release) { 'Release' } else { 'Debug' }

function Get-JavaMajor([string]$javaHome) {
    $rel = Join-Path $javaHome 'release'
    if (-not (Test-Path $rel)) { return 0 }
    $line = Select-String -Path $rel -Pattern '^JAVA_VERSION="(\d+)' | Select-Object -First 1
    if ($line) { return [int]$line.Matches[0].Groups[1].Value }
    return 0
}

# ---------- JDK：Gradle 8.13 + AGP 8.12 需要 JDK 17–23 ----------
function Find-Jdk {
    $candidates = @()
    if ($env:JAVA_HOME) { $candidates += $env:JAVA_HOME }
    foreach ($dir in @("$env:ProgramFiles\Microsoft", "$env:ProgramFiles\Eclipse Adoptium",
                       "$env:ProgramFiles\Java", "$env:ProgramFiles\Zulu")) {
        if (Test-Path $dir) {
            $candidates += Get-ChildItem $dir -Directory | Sort-Object Name -Descending | ForEach-Object FullName
        }
    }
    $candidates += "$env:ProgramFiles\Android\Android Studio\jbr"
    foreach ($c in $candidates) {
        $c = $c.TrimEnd('\')
        $major = Get-JavaMajor $c
        if ($major -ge 17 -and $major -le 23 -and (Test-Path "$c\bin\java.exe")) { return $c }
    }
    return $null
}

$jdk = Find-Jdk
if (-not $jdk) { throw '找不到 JDK 17–23。請安裝（例如 winget install Microsoft.OpenJDK.17）或設定 JAVA_HOME。' }
$env:JAVA_HOME = $jdk
Write-Host "JDK : $jdk (Java $(Get-JavaMajor $jdk))"

# ---------- Android SDK ----------
$localProps = Join-Path $root 'local.properties'
if (-not (Test-Path $localProps)) {
    $sdk = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, "$env:LOCALAPPDATA\Android\Sdk") |
        Where-Object { $_ -and (Test-Path $_) } | Select-Object -First 1
    if (-not $sdk) { throw '找不到 Android SDK。請安裝 Android Studio，或設定 ANDROID_HOME。' }
    # properties 檔裡 \ 和 : 要跳脫
    $escaped = ($sdk -replace '\\', '/') -replace ':', '\:'
    [IO.File]::WriteAllText($localProps, "sdk.dir=$escaped`n")
    Write-Host "SDK : $sdk（已寫入 local.properties）"
} else {
    Write-Host "SDK : $((Get-Content $localProps | Select-String '^sdk.dir=') -replace '^sdk.dir=', '' -replace '\\:', ':')"
}

# ---------- Gradle ----------
$tasks = @()
if ($Clean) { $tasks += 'clean' }
$tasks += "assemble$variant"
if ($Lint) { $tasks += "lint$variant" }
if ($Install) { $tasks += "install$variant" }

function Invoke-Gradle([string[]]$t) {
    Write-Host "`n> gradlew $($t -join ' ')" -ForegroundColor Cyan
    & (Join-Path $root 'gradlew.bat') -p $root --console=plain @t
    if ($LASTEXITCODE -ne 0) { throw "Gradle 失敗（exit $LASTEXITCODE）" }
}

$sw = [Diagnostics.Stopwatch]::StartNew()
Push-Location $root
try {
    # Windows 上 Gradle daemon 會鎖住 lint 的 jar，clean 刪不掉：先停 daemon，clean 也分開跑
    if ($Clean) {
        & (Join-Path $root 'gradlew.bat') --stop | Out-Null
        Invoke-Gradle @('clean')
        $tasks = $tasks | Where-Object { $_ -ne 'clean' }
    }
    Invoke-Gradle $tasks
} finally {
    Pop-Location
}

# ---------- 結果 ----------
$apkDir = Join-Path $root "app\build\outputs\apk\$($variant.ToLower())"
$apk = Get-ChildItem $apkDir -Filter *.apk | Sort-Object LastWriteTime -Descending | Select-Object -First 1
Write-Host ''
Write-Host "完成，用時 $([int]$sw.Elapsed.TotalSeconds) 秒" -ForegroundColor Green
if ($apk) { Write-Host "APK : $($apk.FullName)（$([math]::Round($apk.Length / 1MB, 1)) MB）" }
if ($Lint) { Write-Host "Lint: $(Join-Path $root "app\build\reports\lint-results-$($variant.ToLower()).html")" }
if ($Install) { Write-Host '已安裝到手機' }
