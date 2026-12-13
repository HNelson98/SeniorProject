# SRS R-19: overwrite 8 bytes in the most recently added encrypted document.
# Then open that document in UrbanSafe: it must show "Integrity check failed".
# Usage:  .\tools\tamper.ps1
param([string]$Package = "com.henrynelson.urbansafe", [int]$Offset = 100)
$ErrorActionPreference = "Stop"
$doc = (adb shell run-as $Package ls -t files/vault/docs | Select-Object -First 1).Trim()
if (-not $doc) { throw "No documents in the vault yet." }
Write-Host "Before:" ; adb shell run-as $Package od -A d -t x1 -j $Offset -N 8 "files/vault/docs/$doc"
adb shell run-as $Package dd if=/dev/zero of="files/vault/docs/$doc" bs=1 seek=$Offset count=8 conv=notrunc 2>$null
Write-Host "After:"  ; adb shell run-as $Package od -A d -t x1 -j $Offset -N 8 "files/vault/docs/$doc"
Write-Host "Modified files/vault/docs/$doc (the last document you added). Open it in the app." -ForegroundColor Yellow
