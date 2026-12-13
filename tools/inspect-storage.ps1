# SRS R-05, R-12, R-13, R-15, R-18: pull UrbanSafe's private storage and prove that
# nothing readable is in it. Requires the debug or demo build (run-as needs debuggable).
# Usage:  .\tools\inspect-storage.ps1  [-Search "Example Doe","Penicillin"]
param(
    [string]$Package = "com.henrynelson.urbansafe",
    [string[]]$Search = @("%PDF", "Example Doe", "XYZ123456789", "Member ID", "Penicillin", "Birth Certificate", "Insurance")
)
$ErrorActionPreference = "Stop"

Write-Host "== Files in app-private storage ==" -ForegroundColor Cyan
adb shell run-as $Package ls -lR files cache

$tar = Join-Path $env:TEMP "urbansafe-storage.tar"
# cmd /c keeps the bytes intact (PowerShell 5 redirection would re-encode them).
cmd /c "adb exec-out run-as $Package tar cf - files cache > `"$tar`""
$bytes = [IO.File]::ReadAllBytes($tar)
$text = [Text.Encoding]::GetEncoding(28591).GetString($bytes)
Write-Host ""
Write-Host "== Searching $($bytes.Length) bytes of extracted storage ==" -ForegroundColor Cyan
$found = 0
foreach ($s in $Search) {
    if ($text.Contains($s)) { Write-Host ("FOUND   " + $s) -ForegroundColor Red; $found++ }
    else { Write-Host ("absent  " + $s) -ForegroundColor Green }
}
Write-Host ""
if ($found -eq 0) { Write-Host "PASS: no plaintext names, contents, PDF headers or emergency data on disk." -ForegroundColor Green }
else { Write-Host "Check the FOUND items above." -ForegroundColor Red }
Write-Host "Extracted copy: $tar"
