# Start the local application with its Java and database prerequisites.
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

# Switch Windows PowerShell 5.1 console to UTF-8 (65001) so Gradle & Spring Boot logs render Chinese cleanly.
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
try {
    if (Test-Path "$env:SystemRoot\System32\chcp.com") {
        & "$env:SystemRoot\System32\chcp.com" 65001 > $null
    }
    [Console]::InputEncoding = $utf8NoBom
    [Console]::OutputEncoding = $utf8NoBom
} catch {
    # Ignore when running without an interactive console handle (e.g. redirected stdout/stderr).
}
$OutputEncoding = $utf8NoBom

if (-not $env:JAVA_HOME -or -not (Test-Path "$env:JAVA_HOME/bin/java.exe")) {
    $jdk = Get-ChildItem "$env:USERPROFILE/.gradle/jdks" -Directory -ErrorAction SilentlyContinue |
        Where-Object { Test-Path "$($_.FullName)/bin/java.exe" } | Select-Object -First 1
    if (-not $jdk) { throw 'Please install JDK 21 and configure JAVA_HOME.' }
    $env:JAVA_HOME = $jdk.FullName
}
$env:Path = "$env:JAVA_HOME/bin;$env:Path"
$env:SERVER_ADDRESS = '127.0.0.1'
if ($env:JAVA_TOOL_OPTIONS -notmatch 'jdk.net.unixdomain.tmpdir') {
    $env:JAVA_TOOL_OPTIONS = "$env:JAVA_TOOL_OPTIONS -Djdk.net.unixdomain.tmpdir=$env:SystemRoot\Temp".Trim()
}
if ($env:GRADLE_OPTS -notmatch 'stdout\.encoding') {
    $env:GRADLE_OPTS = "$env:GRADLE_OPTS -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8".Trim()
}
if (-not (Test-Path 'db/getjobs.db')) {
    throw 'Missing db/getjobs.db. Download getjobs.db.template from Releases and rename it; see README.'
}
$gradleArgs = @('bootRun')
if (-not ($args | Where-Object { $_ -like '--console*' })) {
    $gradleArgs += '--console=plain'
}
$gradleArgs += $args
& ./gradlew.bat @gradleArgs
exit $LASTEXITCODE
