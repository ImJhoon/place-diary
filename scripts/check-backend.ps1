[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$compose = @('compose', '-p', 'place-diary-test', '-f', 'Backend/compose.test.yml')
$log = Join-Path ([IO.Path]::GetTempPath()) ("place-diary-build-{0}.log" -f [guid]::NewGuid())
$oldUrl = $env:SPRING_DATASOURCE_URL
$oldUser = $env:SPRING_DATASOURCE_USERNAME
$oldPassword = $env:SPRING_DATASOURCE_PASSWORD
$oldRedisHost = $env:SPRING_DATA_REDIS_HOST
$oldRedisPort = $env:SPRING_DATA_REDIS_PORT
$started = @()
Push-Location (Split-Path $PSScriptRoot)
try {
    foreach ($service in @('db', 'redis')) {
        $existing = docker @compose ps --all -q $service
        if ($LASTEXITCODE) { throw "Cannot inspect test service $service. Check Docker." }
        if ($existing) {
            $running = docker @compose ps --status running -q $service
            if ($LASTEXITCODE -or !$running) { throw "Test service $service exists but is stopped. Start it before testing." }
        } else {
            $started += $service
        }
        docker @compose up -d --no-recreate --wait $service
        if ($LASTEXITCODE) { throw "Test service $service startup failed." }
    }

    $env:SPRING_DATASOURCE_URL = 'jdbc:postgresql://127.0.0.1:15433/place_diary_test'
    $env:SPRING_DATASOURCE_USERNAME = 'place_diary_test'
    $env:SPRING_DATASOURCE_PASSWORD = 'place_diary_test_local'
    $env:SPRING_DATA_REDIS_HOST = '127.0.0.1'
    $env:SPRING_DATA_REDIS_PORT = '16379'
    # PowerShell 5 converts redirected native stderr to ErrorRecord objects.
    $ErrorActionPreference = 'Continue'
    & .\Backend\gradlew.bat -p Backend spotlessCheck build --console=plain *> $log
    $code = $LASTEXITCODE
    $ErrorActionPreference = 'Stop'
    if ($code -ne 0 -or !(Select-String -LiteralPath $log -Pattern 'BUILD SUCCESSFUL' -Quiet)) {
        Get-Content -LiteralPath $log -Tail 20
        throw "Gradle failed. Log: $log"
    }
    "[PASS] Spotless, build and tests. Log: $log"
} finally {
    $env:SPRING_DATASOURCE_URL = $oldUrl
    $env:SPRING_DATASOURCE_USERNAME = $oldUser
    $env:SPRING_DATASOURCE_PASSWORD = $oldPassword
    $env:SPRING_DATA_REDIS_HOST = $oldRedisHost
    $env:SPRING_DATA_REDIS_PORT = $oldRedisPort
    try {
        if ($started.Count -eq 2) {
            docker @compose down
            if ($LASTEXITCODE) { throw 'Test project cleanup failed.' }
        } elseif ($started.Count -gt 0) {
            docker @compose rm --stop --force @started
            if ($LASTEXITCODE) { throw 'Test service cleanup failed.' }
        }
    } finally { Pop-Location }
}
