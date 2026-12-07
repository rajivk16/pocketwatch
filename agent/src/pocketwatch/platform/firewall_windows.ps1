# Pocketwatch firewall rules (Windows). Runs elevated, started by `pocketwatch setup` / `pocketwatch uninstall`
# through one UAC prompt. It only adds or removes rules named "Pocketwatch (...)", and removes inbound BLOCK
# rules for the given Python programs (Windows adds those when its first-run prompt is dismissed, and a block
# rule beats every allow rule). Private and domain networks only; the program rules cover only our ports.
param(
    [Parameter(Mandatory = $true)][ValidateSet("open", "close")][string]$Action,
    [Parameter(Mandatory = $true)][ValidateRange(1024, 65535)][int]$Port,
    [string[]]$Programs = @()
)
$ErrorActionPreference = "Stop"

Get-NetFirewallRule -DisplayName "Pocketwatch (*" -ErrorAction SilentlyContinue | Remove-NetFirewallRule
if ($Action -eq "close") { exit 0 }

foreach ($program in $Programs) {
    Get-NetFirewallApplicationFilter -Program $program -ErrorAction SilentlyContinue |
        Get-NetFirewallRule -ErrorAction SilentlyContinue |
        Where-Object { $_.Direction -eq "Inbound" -and $_.Action -eq "Block" } |
        Remove-NetFirewallRule
}

New-NetFirewallRule -DisplayName "Pocketwatch (TCP $Port)" -Direction Inbound -Action Allow -Protocol TCP `
    -LocalPort $Port -Profile Private,Domain | Out-Null
foreach ($program in $Programs) {
    $exe = Split-Path -Leaf $program
    New-NetFirewallRule -DisplayName "Pocketwatch (TCP, $exe)" -Direction Inbound -Action Allow `
        -Protocol TCP -LocalPort $Port -Program $program -Profile Private,Domain | Out-Null
    New-NetFirewallRule -DisplayName "Pocketwatch (UDP, $exe)" -Direction Inbound -Action Allow `
        -Protocol UDP -LocalPort 5353 -Program $program -Profile Private,Domain | Out-Null
}
exit 0
