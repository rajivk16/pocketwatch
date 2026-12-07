# Optional, Windows only: lets Pocketwatch show processor temperature, fan speeds and drive temperatures.
#
# Windows gives those readings only to programs running as administrator, and the Pocketwatch agent never runs
# as administrator. HWiNFO64 (free, https://www.hwinfo.com) can: this script makes it start at sign-in with
# administrator rights, so it can read the sensors and publish the ones you tick ("Report value in Gadget") to
# HKCU\Software\HWiNFO64\VSB, where the agent reads them as you. The agent never starts or elevates HWiNFO.
#
# Run once, from an administrator PowerShell window (right-click PowerShell, Run as administrator):
#   powershell -ExecutionPolicy Bypass -File .\setup-hwinfo.ps1
# Then in HWiNFO: Sensors window, right-click each reading you want (CPU Package, fans, drive temperatures),
# "Report value in Gadget". docs/SENSORS.md has the details.
#
# Running it again replaces the task. To remove it:  Unregister-ScheduledTask -TaskName "HWiNFO for Pocketwatch"
param(
    [string]$Exe = "C:\Program Files\HWiNFO64\HWiNFO64.EXE",
    [string]$Task = "HWiNFO for Pocketwatch"
)
$ErrorActionPreference = "Stop"
$log = Join-Path ([IO.Path]::GetTempPath()) "pocketwatch-setup-hwinfo.log"
Start-Transcript -Path $log -Force | Out-Null
try {
    $me = [Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()
    if (-not $me.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
        throw "this window is not running as administrator: right-click PowerShell, Run as administrator, then run the script again"
    }
    if (-not (Test-Path -LiteralPath $Exe)) { throw "HWiNFO64 is not at $Exe (install it from https://www.hwinfo.com, or pass -Exe)" }
    $user = "$env:USERDOMAIN\$env:USERNAME"

    # 1. At this user's sign-in, with the highest rights (HWiNFO needs them for the CPU and drive sensors).
    $action = New-ScheduledTaskAction -Execute $Exe -WorkingDirectory (Split-Path -Parent $Exe)
    $trigger = New-ScheduledTaskTrigger -AtLogOn -User $user
    $principal = New-ScheduledTaskPrincipal -UserId $user -LogonType Interactive -RunLevel Highest
    $settings = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries `
        -ExecutionTimeLimit ([TimeSpan]::Zero) -MultipleInstances IgnoreNew
    Register-ScheduledTask -TaskName $Task -Action $action -Trigger $trigger -Principal $principal `
        -Settings $settings -Description "Starts HWiNFO64 so Pocketwatch can show temperatures and fans" -Force | Out-Null
    "Task '$Task' registered for $user (starts at sign-in, runs on battery, no time limit)."

    # 2. Start it now unless it already runs, and check that it really did (a task can fail to launch silently:
    #    0x800702E4 means "requires elevation"). This window is elevated, so starting HWiNFO directly is the fallback.
    function Test-HwinfoRunning { [bool](Get-Process -Name "HWiNFO64" -ErrorAction SilentlyContinue) }
    if (Test-HwinfoRunning) {
        "HWiNFO64 is already running."
    } else {
        Start-ScheduledTask -TaskName $Task
        for ($i = 0; $i -lt 10 -and -not (Test-HwinfoRunning); $i++) { Start-Sleep -Seconds 1 }
        if (Test-HwinfoRunning) {
            "HWiNFO64 started."
        } else {
            $r = (Get-ScheduledTaskInfo -TaskName $Task).LastTaskResult
            "The task did not start HWiNFO64 (result 0x{0:X}); starting it directly." -f $r
            Start-Process -FilePath $Exe -WorkingDirectory (Split-Path -Parent $Exe)
            for ($i = 0; $i -lt 10 -and -not (Test-HwinfoRunning); $i++) { Start-Sleep -Seconds 1 }
            if (Test-HwinfoRunning) { "HWiNFO64 started." } else { "FAILED: HWiNFO64 is not running; start it from the Start menu." }
        }
    }
    "Next: in HWiNFO's Sensors window, right-click each reading you want and choose 'Report value in Gadget'."
} catch {
    "FAILED: $_"
} finally {
    Stop-Transcript | Out-Null
}
