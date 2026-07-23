[CmdletBinding()]
param(
    [string]$GatewayUrl = "http://localhost:8080",
    [string]$Origin = ""
)

$ErrorActionPreference = "Stop"
Set-StrictMode -Version Latest
Add-Type -AssemblyName System.Net.Http

$handler = $null
$client = $null
$checks = [System.Collections.Generic.List[object]]::new()

function Add-Check {
    param(
        [string]$Name,
        [int]$StatusCode,
        [string]$Detail
    )

    [void]$checks.Add([pscustomobject]@{
            name   = $Name
            status = $StatusCode
            detail = $Detail
        })
}

function Assert-Status {
    param(
        [object]$Response,
        [int]$Expected,
        [string]$Name
    )

    if ($Response.StatusCode -ne $Expected) {
        $body = if ([string]::IsNullOrWhiteSpace($Response.Body)) { "<empty>" } else { $Response.Body.Trim() }
        throw "$Name expected HTTP $Expected but received $($Response.StatusCode): $body"
    }
}

function Assert-ApiSuccess {
    param(
        [object]$Response,
        [string]$Name
    )

    Assert-Status $Response 200 $Name
    if ([string]::IsNullOrWhiteSpace($Response.Body)) {
        throw "$Name returned an empty response body"
    }

    try {
        $payload = $Response.Body | ConvertFrom-Json
    }
    catch {
        throw "$Name returned invalid JSON: $($_.Exception.Message)"
    }

    if (-not ($payload.PSObject.Properties.Name -contains "code") -or $payload.code -ne "OK") {
        throw "$Name returned an unsuccessful API response: $($Response.Body)"
    }
    if (-not ($payload.PSObject.Properties.Name -contains "data")) {
        throw "$Name response is missing data: $($Response.Body)"
    }

    return $payload
}

function Invoke-SmokeHttp {
    param(
        [ValidateSet("GET", "POST")]
        [string]$Method,
        [string]$Path,
        [object]$Body = $null,
        [string]$RequestOrigin,
        [string]$BearerToken,
        [string]$Cookie,
        [hashtable]$ExtraHeaders = @{}
    )

    $httpMethod = if ($Method -eq "GET") { [System.Net.Http.HttpMethod]::Get } else { [System.Net.Http.HttpMethod]::Post }
    $request = [System.Net.Http.HttpRequestMessage]::new($httpMethod, "$baseUrl$Path")
    try {
        [void]$request.Headers.Accept.Add([System.Net.Http.Headers.MediaTypeWithQualityHeaderValue]::new("application/json"))
        [void]$request.Headers.TryAddWithoutValidation("Origin", $RequestOrigin)
        if (-not [string]::IsNullOrWhiteSpace($BearerToken)) {
            [void]$request.Headers.TryAddWithoutValidation("Authorization", "Bearer $BearerToken")
        }
        if (-not [string]::IsNullOrWhiteSpace($Cookie)) {
            [void]$request.Headers.TryAddWithoutValidation("Cookie", $Cookie)
        }
        foreach ($header in $ExtraHeaders.GetEnumerator()) {
            [void]$request.Headers.TryAddWithoutValidation([string]$header.Key, [string]$header.Value)
        }

        if ($null -ne $Body) {
            $json = $Body | ConvertTo-Json -Depth 10 -Compress
            $request.Content = [System.Net.Http.StringContent]::new(
                $json,
                [System.Text.Encoding]::UTF8,
                "application/json")
        }

        $response = $client.SendAsync($request).GetAwaiter().GetResult()
        try {
            $responseBody = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult()
            $setCookies = @()
            if ($response.Headers.Contains("Set-Cookie")) {
                $setCookies = @($response.Headers.GetValues("Set-Cookie"))
            }
            return [pscustomobject]@{
                StatusCode  = [int]$response.StatusCode
                Body        = $responseBody
                ContentType = if ($null -eq $response.Content.Headers.ContentType) { "" } else { [string]$response.Content.Headers.ContentType.MediaType }
                SetCookies  = $setCookies
            }
        }
        finally {
            $response.Dispose()
        }
    }
    finally {
        $request.Dispose()
    }
}

function Assert-FrontendIndex {
    param(
        [object]$Response,
        [string]$Name
    )

    Assert-Status $Response 200 $Name
    if ($Response.ContentType -notlike "text/html*") {
        throw "$Name did not return HTML; content type was '$($Response.ContentType)'"
    }
    if ($Response.Body -notmatch '(?is)<div id="app"></div>') {
        throw "$Name did not return the frontend mount point"
    }
    if ($Response.Body -notmatch '(?is)<title>[^<]+</title>') {
        throw "$Name did not return the frontend document title"
    }
    if ($Response.Body -notmatch '(?is)<script[^>]+src="/assets/[^" ]+\.js"') {
        throw "$Name did not return a built frontend JavaScript asset; a stub response is not accepted"
    }
}

try {
    try {
        $gatewayUri = [System.Uri]$GatewayUrl
    }
    catch {
        throw "GatewayUrl is not a valid absolute URI: $GatewayUrl"
    }
    if (-not $gatewayUri.IsAbsoluteUri -or $gatewayUri.Scheme -notin @("http", "https")) {
        throw "GatewayUrl must be an absolute http or https URI: $GatewayUrl"
    }

    $baseUrl = $gatewayUri.GetLeftPart([System.UriPartial]::Authority).TrimEnd("/")
    $effectiveOrigin = if ([string]::IsNullOrWhiteSpace($Origin)) { $baseUrl } else { $Origin.TrimEnd("/") }
    $suffix = [System.Guid]::NewGuid().ToString("N")
    $email = "q01-frontend-smoke-$suffix@example.test"
    $password = "Q01-Smoke-$suffix"
    $nickname = "Q01 Smoke $suffix"

    $handler = [System.Net.Http.HttpClientHandler]::new()
    $handler.UseCookies = $false
    $handler.AllowAutoRedirect = $false
    $client = [System.Net.Http.HttpClient]::new($handler)
    $client.Timeout = [System.TimeSpan]::FromSeconds(20)

    $root = Invoke-SmokeHttp GET "/" -RequestOrigin $effectiveOrigin
    Assert-FrontendIndex $root "root"
    Add-Check "root" $root.StatusCode "frontend index with mount point and built asset"

    $deepLink = Invoke-SmokeHttp GET "/community/q01-frontend-smoke" -RequestOrigin $effectiveOrigin
    Assert-FrontendIndex $deepLink "SPA deep link"
    Add-Check "spaDeepLink" $deepLink.StatusCode "deep link falls back to the frontend index"

    $health = Invoke-SmokeHttp GET "/api/actuator/health" -RequestOrigin $effectiveOrigin
    Assert-Status $health 200 "health"
    try {
        $healthPayload = $health.Body | ConvertFrom-Json
    }
    catch {
        throw "health returned invalid JSON: $($_.Exception.Message)"
    }
    if (-not ($healthPayload.PSObject.Properties.Name -contains "status") -or $healthPayload.status -ne "UP") {
        throw "health did not report status UP: $($health.Body)"
    }
    Add-Check "health" $health.StatusCode "actuator status is UP"

    $blockedWs = Invoke-SmokeHttp GET "/api/ws" -RequestOrigin "https://invalid-origin.example" -ExtraHeaders @{
        Upgrade    = "websocket"
        Connection = "Upgrade"
    }
    Assert-Status $blockedWs 403 "WebSocket invalid Origin"
    Add-Check "websocketInvalidOrigin" $blockedWs.StatusCode "invalid Origin rejected before WebSocket upgrade"

    $registration = Invoke-SmokeHttp POST "/api/auth/register" -RequestOrigin $effectiveOrigin -Body @{
        email    = $email
        password = $password
        nickname = $nickname
    }
    $registered = Assert-ApiSuccess $registration "register"
    if ([string]::IsNullOrWhiteSpace([string]$registered.data.id)) {
        throw "register did not return a user id"
    }
    Add-Check "register" $registration.StatusCode "temporary user created"

    $login = Invoke-SmokeHttp POST "/api/auth/login" -RequestOrigin $effectiveOrigin -Body @{
        email    = $email
        password = $password
    }
    $loggedIn = Assert-ApiSuccess $login "login"
    $accessToken = [string]$loggedIn.data.accessToken
    if ([string]::IsNullOrWhiteSpace($accessToken)) {
        throw "login did not return an access token"
    }
    $refreshCookie = $null
    foreach ($setCookie in $login.SetCookies) {
        if ($setCookie -match '(?i)^\s*(heart_island_refresh=[^;]+)') {
            $refreshCookie = $Matches[1]
            break
        }
    }
    if ([string]::IsNullOrWhiteSpace($refreshCookie)) {
        throw "login response did not contain a heart_island_refresh Set-Cookie header"
    }
    Add-Check "login" $login.StatusCode "access token issued and refresh Set-Cookie present"

    $me = Invoke-SmokeHttp GET "/api/users/me" -RequestOrigin $effectiveOrigin -BearerToken $accessToken -Cookie $refreshCookie
    $mePayload = Assert-ApiSuccess $me "users/me"
    if ([string]$mePayload.data.id -ne [string]$registered.data.id) {
        throw "users/me returned a different user than the registered account"
    }
    Add-Check "usersMe" $me.StatusCode "authenticated profile matches the temporary user"

    $posts = Invoke-SmokeHttp GET "/api/posts?limit=5" -RequestOrigin $effectiveOrigin -BearerToken $accessToken -Cookie $refreshCookie
    $postsPayload = Assert-ApiSuccess $posts "posts list"
    if ($null -eq $postsPayload.data) {
        throw "posts list returned null data"
    }
    Add-Check "postsList" $posts.StatusCode "authenticated REST post listing returned data"

    $createdPost = Invoke-SmokeHttp POST "/api/posts" -RequestOrigin $effectiveOrigin -BearerToken $accessToken -Cookie $refreshCookie -Body @{
        content      = "Q-01 frontend Compose smoke $suffix"
        anonymous    = $false
        topics       = @("Q01")
        emotionTags  = @("HOPEFUL")
        imageFileIds = @()
    }
    $createdPostPayload = Assert-ApiSuccess $createdPost "posts create"
    if ([string]::IsNullOrWhiteSpace([string]$createdPostPayload.data.id)) {
        throw "posts create did not return a post id"
    }
    Add-Check "postsCreate" $createdPost.StatusCode "authenticated REST post creation returned a post"

    [pscustomobject]@{
        status      = "passed"
        gatewayUrl  = $baseUrl
        origin      = $effectiveOrigin
        userEmail   = $email
        createdPost = [string]$createdPostPayload.data.id
        checks      = $checks.ToArray()
    } | ConvertTo-Json -Depth 8 -Compress
    exit 0
}
catch {
    [Console]::Error.WriteLine(([pscustomobject]@{
            status     = "failed"
            gatewayUrl = if ($null -ne $baseUrl) { $baseUrl } else { $GatewayUrl }
            origin     = if ($null -ne $effectiveOrigin) { $effectiveOrigin } else { $Origin }
            checks     = $checks.ToArray()
            error      = $_.Exception.Message
        } | ConvertTo-Json -Depth 8 -Compress))
    exit 1
}
finally {
    if ($null -ne $client) {
        $client.Dispose()
    }
    if ($null -ne $handler) {
        $handler.Dispose()
    }
}
