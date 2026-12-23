# Pairs this computer with an Android phone over Wi-Fi, once.
# On the phone: Developer options > Wireless debugging > Pair device with pairing code.
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
Write-Host "Waiting for the pairing window on the phone (up to 3 minutes)..."
$at = $null
$deadline = (Get-Date).AddMinutes(3)
while (-not $at -and (Get-Date) -lt $deadline) {
    $found = & $adb mdns services | Select-String '_adb-tls-pairing\._tcp\.?\s+(\S+:\d+)' | Select-Object -First 1
    if ($found) { $at = $found.Matches[0].Groups[1].Value } else { Start-Sleep -Milliseconds 700 }
}
if (-not $at) { Write-Host "The phone's pairing window was not found."; exit 1 }
Write-Host "Found $at. Type the 6 digits shown on the phone:"
& $adb pair $at
