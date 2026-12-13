# SRS R-26 and R-43 test files. Takes a real backup and writes two broken copies:
#   *-version7.usbk : header version changed to 7   -> "Unsupported backup version 7"
#   *-tampered.usbk : one byte flipped in the middle -> "Wrong passphrase, or ... modified"
# Usage:  .\tools\make-bad-backup.ps1 -Backup .\urbansafe-backup-2026-11-28.usbk -Push
param([Parameter(Mandatory = $true)][string]$Backup, [switch]$Push)
$ErrorActionPreference = "Stop"
$bytes = [IO.File]::ReadAllBytes((Resolve-Path $Backup))
$base = [IO.Path]::Combine([IO.Path]::GetDirectoryName((Resolve-Path $Backup)), [IO.Path]::GetFileNameWithoutExtension($Backup))

$v = [byte[]]$bytes.Clone(); $v[4] = 0; $v[5] = 7
[IO.File]::WriteAllBytes("$base-version7.usbk", $v)

$t = [byte[]]$bytes.Clone(); $mid = [int]($t.Length / 2); $t[$mid] = $t[$mid] -bxor 1
[IO.File]::WriteAllBytes("$base-tampered.usbk", $t)

Write-Host "Header (first 64 bytes) of the original:"
($bytes[0..63] | ForEach-Object { $_.ToString("X2") }) -join " "
Write-Host "Wrote $base-version7.usbk and $base-tampered.usbk"
if ($Push) {
    adb push "$base-version7.usbk" /sdcard/Download/ | Out-Null
    adb push "$base-tampered.usbk" /sdcard/Download/ | Out-Null
    Write-Host "Pushed both to the emulator's Download folder."
}
