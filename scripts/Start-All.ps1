$ErrorActionPreference = "Stop"
$projectRoot = Split-Path -Parent $PSScriptRoot

# 1. Ensure PostgreSQL is running
& (Join-Path $PSScriptRoot "Start-Postgres.ps1")

# 2. Ensure JAVA_HOME points to JDK 17+
if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME "bin\java.exe"))) {
    $jdk = "C:\Program Files\Eclipse Adoptium\jdk-17.0.20.8-hotspot"
    if (Test-Path (Join-Path $jdk "bin\java.exe")) { $env:JAVA_HOME = $jdk }
}

# 3. Launch Backend and Frontend in separate PowerShell windows
Write-Host "Launching Layoutly Backend (http://localhost:8080)..."
Start-Process powershell -ArgumentList "-NoExit", "-Command", "`$env:JAVA_HOME='$env:JAVA_HOME'; cd '$projectRoot'; .\scripts\Start-Backend.ps1"

Write-Host "Launching Layoutly Frontend (http://localhost:5173)..."
Start-Process powershell -ArgumentList "-NoExit", "-Command", "cd '$projectRoot\layoutly-fe'; npm run dev"

Write-Host "Done! Open http://localhost:5173 in your browser once both servers finish starting."
