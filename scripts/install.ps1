# Pocketwatch installer for Windows. Runs as you; the only administrator step is the firewall prompt that
# `pocketwatch setup` shows (Windows asks you to press Yes).
#
#   powershell -ExecutionPolicy Bypass -c "irm https://github.com/rajivk16/pocketwatch/releases/latest/download/install.ps1 | iex"
#
# 1. installs uv (Astral's Python tool manager) if it is missing: the release zip for a pinned version, checked
#    against a pinned SHA-256, into %USERPROFILE%\.local\bin;
# 2. downloads this release's Pocketwatch wheel and its dependency lock, and checks both SHA-256s;
# 3. installs Pocketwatch with uv (uv brings its own Python 3.12 if needed), every dependency at the exact
#    version in the lock and checked against the lock's hashes;
# 4. runs `pocketwatch setup`: login entry, firewall, starts the agent.
#
# $env:PW_NO_MODIFY_PATH = "1" leaves your PATH alone.
# Testing a local build: $env:PW_INSTALL_FROM = "<wheel>"; $env:PW_LOCK_FROM = "<requirements.txt>".
# It never calls exit: pasted into a window with `irm | iex`, that would close the window.
$ErrorActionPreference = "Stop"

$PwVersion = if ($env:PW_VERSION) { $env:PW_VERSION } else { "__PW_VERSION__" }
$PwWheelSha256 = "__PW_WHEEL_SHA256__"
$PwLockSha256 = "__PW_LOCK_SHA256__"
$UvVersion = "0.13.6"
$UvZip = @{  # the official checksums published with uv's release
    "x86_64"  = "a2a8820d5eea32f08ef467ef3b7f66883a9b076d5737a2fc2fbb5f458d1bb50f"
    "aarch64" = "c2426c0c8e28b53d8c440e47a18d96ad4db51e159866c0e81435b196d7f0081c"
}
$Repo = "https://github.com/rajivk16/pocketwatch"
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

function Invoke-Quietly([scriptblock]$Command) {
    # Windows PowerShell 5.1 turns a native command's redirected stderr into an error under "Stop".
    $saved = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try { & $Command *> $null } finally { $ErrorActionPreference = $saved }
}

function Test-Sha256($Path, $Expected, $What) {
    $got = (Get-FileHash -Algorithm SHA256 -Path $Path).Hash.ToLower()
    if ($got -ne $Expected) { throw "$What checksum mismatch (expected $Expected, got $got); not installing" }
}

$bin = Join-Path $env:USERPROFILE ".local\bin"
$env:Path = "$bin;$env:Path"
if (-not (Get-Command uv -ErrorAction SilentlyContinue)) {
    Write-Host "Installing uv $UvVersion (the Python tool manager Pocketwatch runs on)..."
    $arch = if ($env:PROCESSOR_ARCHITECTURE -eq "ARM64") { "aarch64" } else { "x86_64" }
    $work = Join-Path ([IO.Path]::GetTempPath()) ("uv-" + [guid]::NewGuid())
    New-Item -ItemType Directory -Path $work | Out-Null
    $zip = Join-Path $work "uv.zip"
    Invoke-WebRequest -UseBasicParsing -OutFile $zip `
        -Uri "https://github.com/astral-sh/uv/releases/download/$UvVersion/uv-$arch-pc-windows-msvc.zip"
    Test-Sha256 -Path $zip -Expected $UvZip[$arch] -What "uv"
    Expand-Archive -Path $zip -DestinationPath $work -Force
    New-Item -ItemType Directory -Path $bin -Force | Out-Null
    foreach ($exe in "uv.exe", "uvx.exe", "uvw.exe") { Copy-Item (Join-Path $work $exe) $bin -Force }
    Remove-Item $work -Recurse -Force -ErrorAction SilentlyContinue
    if (-not (Get-Command uv -ErrorAction SilentlyContinue)) { throw "uv did not install; see https://docs.astral.sh/uv/" }
}

if ($env:PW_INSTALL_FROM) {
    $wheel = $env:PW_INSTALL_FROM
    $lock = $env:PW_LOCK_FROM
    if (-not $lock) { throw "Set PW_LOCK_FROM to the requirements.txt that goes with the wheel" }
} else {
    if (($PwVersion + $PwWheelSha256 + $PwLockSha256) -like "*__PW_*") {
        throw "This copy of the installer is not from a release; use the link on $Repo/releases"
    }
    $number = $PwVersion.TrimStart("v")
    $dir = Join-Path ([IO.Path]::GetTempPath()) ("pocketwatch-" + [guid]::NewGuid())
    New-Item -ItemType Directory -Path $dir | Out-Null
    $wheel = Join-Path $dir "pocketwatch-$number-py3-none-any.whl"
    $lock = Join-Path $dir "pocketwatch-$number-requirements.txt"
    Write-Host "Downloading Pocketwatch $PwVersion..."
    Invoke-WebRequest -UseBasicParsing -Uri "$Repo/releases/download/$PwVersion/pocketwatch-$number-py3-none-any.whl" -OutFile $wheel
    Invoke-WebRequest -UseBasicParsing -Uri "$Repo/releases/download/$PwVersion/pocketwatch-$number-requirements.txt" -OutFile $lock
    Test-Sha256 -Path $wheel -Expected ($PwWheelSha256) -What "Wheel"
    Test-Sha256 -Path $lock -Expected ($PwLockSha256) -What "Dependency lock"
}

# Exact versions from the lock; the tool install does not check hashes, so the second step re-installs every
# dependency into the tool's own environment with --require-hashes. A mismatch removes everything.
uv tool install --force --python 3.12 -c $lock $wheel
if ($LASTEXITCODE -ne 0) { throw "uv could not install Pocketwatch" }
$venvPython = Join-Path (uv tool dir) "pocketwatch\Scripts\python.exe"
uv pip install --quiet --require-hashes --reinstall -p $venvPython -r $lock
if ($LASTEXITCODE -ne 0) {
    Invoke-Quietly { uv tool uninstall pocketwatch }
    throw "A dependency did not match the checksum in the lock; nothing was installed"
}
if ($env:PW_NO_MODIFY_PATH -ne "1") { Invoke-Quietly { uv tool update-shell } }
$env:Path = "$(uv tool dir --bin);$env:Path"

Write-Host ""
pocketwatch setup @args
