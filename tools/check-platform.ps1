# SRS R-28 (no network permission) and R-29 (excluded from Android backup).
# Usage:  .\tools\check-platform.ps1
param([string]$Package = "com.henrynelson.urbansafe")
Write-Host "== Permissions requested by the installed app (R-28) ==" -ForegroundColor Cyan
$dump = adb shell dumpsys package $Package
$perms = $dump | Select-String -Pattern "android\.permission\.[A-Z_]+" -AllMatches |
    ForEach-Object { $_.Matches.Value } | Sort-Object -Unique
$perms | ForEach-Object { Write-Host "  $_" }
if ($perms -contains "android.permission.INTERNET" -or $perms -contains "android.permission.ACCESS_NETWORK_STATE") {
    Write-Host "FAIL: a network permission is present" -ForegroundColor Red
} else { Write-Host "PASS: no INTERNET or ACCESS_NETWORK_STATE" -ForegroundColor Green }

Write-Host ""
Write-Host "== Backup flags (R-29) ==" -ForegroundColor Cyan
$dump | Select-String -Pattern "ALLOW_BACKUP|flags=" | Select-Object -First 3 | ForEach-Object { Write-Host "  $_" }
Write-Host "(ALLOW_BACKUP must NOT appear in the flags.)"
adb shell bmgr enable true | Out-Null
adb shell bmgr backupnow $Package
