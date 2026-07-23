[CmdletBinding()]
param(
    [string]$Image = "heart-island-app:local"
)

$ErrorActionPreference = "Stop"
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "../.." )).Path
$jarPath = Join-Path $repoRoot "target/q01-image/app.jar"
$containerId = $null

try {
    $inspect = docker image inspect $Image | ConvertFrom-Json
    if (-not $inspect) {
        throw "Image not found: $Image"
    }

    docker run --rm --entrypoint sh $Image -c "test -x /usr/local/bin/heart-island-entrypoint; test -s /app/app.jar; getent passwd heartisland"
    if ($LASTEXITCODE -ne 0) {
        throw "Runtime image entrypoint or user declaration check failed"
    }
    $runtimeUid = (docker run --rm --user heartisland --entrypoint sh $Image -c "id -u").Trim()
    if ($LASTEXITCODE -ne 0 -or $runtimeUid -eq "0") {
        throw "Runtime image user must not be root"
    }

    New-Item -ItemType Directory -Force (Split-Path $jarPath) | Out-Null
    $containerId = (docker create --entrypoint sh $Image).Trim()
    docker cp "${containerId}:/app/app.jar" $jarPath
    if ($LASTEXITCODE -ne 0) {
        throw "Could not extract the application JAR from $Image"
    }

    $entries = jar tf $jarPath
    $nestedJars = @(
        "BOOT-INF/lib/common-security-0.1.0-SNAPSHOT.jar",
        "BOOT-INF/lib/messaging-0.1.0-SNAPSHOT.jar"
    )
    foreach ($entry in $nestedJars) {
        if ($entries -notcontains $entry) {
            throw "Image JAR is missing expected entry: $entry"
        }
    }

    $unpackRoot = Join-Path $repoRoot "target/q01-image/unpacked"
    New-Item -ItemType Directory -Force $unpackRoot | Out-Null
    Push-Location $unpackRoot
    try {
        foreach ($entry in $nestedJars) {
            jar xf $jarPath $entry
            if ($LASTEXITCODE -ne 0) {
                throw "Could not inspect nested JAR: $entry"
            }
        }
    }
    finally {
        Pop-Location
    }

    $requiredNestedEntries = @{
        "BOOT-INF/lib/common-security-0.1.0-SNAPSHOT.jar" = "cn/heartisland/common/security/auth/AuthenticatedUser.class"
        "BOOT-INF/lib/messaging-0.1.0-SNAPSHOT.jar" = "cn/heartisland/messaging/config/MessagingWebSocketConfiguration.class"
    }
    foreach ($entry in $requiredNestedEntries.Keys) {
        $nestedPath = Join-Path $unpackRoot ($entry.Replace('/', '\'))
        if ((jar tf $nestedPath) -notcontains $requiredNestedEntries[$entry]) {
            throw "Nested application JAR is missing expected entry: $($requiredNestedEntries[$entry])"
        }
    }

    Write-Host "Image verification passed: $Image"
    Write-Host "Image id: $($inspect[0].Id)"
}
finally {
    if ($containerId) {
        docker rm $containerId | Out-Null
    }
    if (Test-Path $jarPath) {
        Remove-Item -Force $jarPath
    }
    $unpackRoot = Join-Path $repoRoot "target/q01-image/unpacked"
    if (Test-Path $unpackRoot) {
        Remove-Item -Recurse -Force $unpackRoot
    }
}
