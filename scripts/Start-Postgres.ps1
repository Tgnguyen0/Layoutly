$ErrorActionPreference = "Stop"
$projectRoot = Split-Path -Parent $PSScriptRoot
$pgRoot = Join-Path $projectRoot ".local-postgres"
$pgBin = Join-Path $pgRoot "pgsql\bin"
$pgData = Join-Path $pgRoot "data"
$pgLog = Join-Path $pgRoot "postgres.log"

if (-not (Test-Path (Join-Path $pgBin "pg_ctl.exe"))) {
    throw "Khong tim thay PostgreSQL portable tai $pgBin."
}

# Read .env for DATABASE_USER, DATABASE_PASSWORD, POSTGRES_DB, POSTGRES_PORT
$dbUser = "layoutly"
$dbPass = "layoutly_local_dev_2026"
$dbName = "layoutly"
$dbPort = "5432"
$envFile = Join-Path $projectRoot ".env"
if (Test-Path $envFile) {
    foreach ($line in Get-Content $envFile) {
        if ($line -match '^\s*DATABASE_USER=(.*)$') { $dbUser = $matches[1].Trim() }
        if ($line -match '^\s*DATABASE_PASSWORD=(.*)$') { $dbPass = $matches[1].Trim() }
        if ($line -match '^\s*POSTGRES_DB=(.*)$') { $dbName = $matches[1].Trim() }
        if ($line -match '^\s*POSTGRES_PORT=(.*)$') { $dbPort = $matches[1].Trim() }
    }
}

$initdb = Join-Path $pgBin "initdb.exe"
$pgCtl = Join-Path $pgBin "pg_ctl.exe"
$psql = Join-Path $pgBin "psql.exe"
$pgIsReady = Join-Path $pgBin "pg_isready.exe"

if (-not (Test-Path (Join-Path $pgData "PG_VERSION"))) {
    Write-Host "Initializing PostgreSQL data directory at $pgData..."
    $pwFile = Join-Path $pgRoot "pwfile.tmp"
    [IO.File]::WriteAllText($pwFile, $dbPass)
    try {
        & $initdb -D $pgData -U postgres -A scram-sha-256 --pwfile="$pwFile" -E UTF8 --no-locale
        if ($LASTEXITCODE -ne 0) { throw "initdb failed with code $LASTEXITCODE" }
    } finally {
        Remove-Item -Force $pwFile -ErrorAction SilentlyContinue
    }
}

& $pgIsReady -h 127.0.0.1 -p $dbPort -q
if ($LASTEXITCODE -ne 0) {
    Write-Host "Starting local PostgreSQL on 127.0.0.1:$dbPort..."
    & $pgCtl -D $pgData -l $pgLog -o "-p $dbPort -h 127.0.0.1" start
    if ($LASTEXITCODE -ne 0) { throw "pg_ctl start failed with code $LASTEXITCODE" }
} else {
    Write-Host "PostgreSQL is already running on 127.0.0.1:$dbPort."
}

$env:PGPASSWORD = $dbPass
$roleExists = & $psql -h 127.0.0.1 -p $dbPort -U postgres -tAc "SELECT 1 FROM pg_roles WHERE rolname='$dbUser'"
if ("$roleExists".Trim() -ne "1") {
    Write-Host "Creating role '$dbUser'..."
    & $psql -h 127.0.0.1 -p $dbPort -U postgres -c "CREATE USER `"$dbUser`" WITH PASSWORD '$dbPass' CREATEDB;"
}
$dbExists = & $psql -h 127.0.0.1 -p $dbPort -U postgres -tAc "SELECT 1 FROM pg_database WHERE datname='$dbName'"
if ("$dbExists".Trim() -ne "1") {
    Write-Host "Creating database '$dbName'..."
    & $psql -h 127.0.0.1 -p $dbPort -U postgres -c "CREATE DATABASE `"$dbName`" OWNER `"$dbUser`";"
}
Write-Host "PostgreSQL ready: jdbc:postgresql://localhost:$dbPort/$dbName (user: $dbUser)"
