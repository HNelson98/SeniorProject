# Copies the synthetic sample documents to the emulator's Download folder so they
# appear in the file picker. Usage:  .\tools\push-samples.ps1
$ErrorActionPreference = "Stop"
$samples = Join-Path $PSScriptRoot "..\samples"
Get-ChildItem $samples -File | ForEach-Object {
    adb push $_.FullName "/sdcard/Download/$($_.Name)" | Out-Null
    Write-Host "Pushed $($_.Name)"
}
Write-Host "Done. In UrbanSafe tap + > Import PDF / Import image > Downloads."
