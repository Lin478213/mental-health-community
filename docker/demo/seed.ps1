param(
    [string]$GatewayUrl = "http://localhost:8080"
)

$ErrorActionPreference = "Stop"

$suffix = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
$password = "Demo-$suffix-Pass-123"

function Invoke-Api {
    param(
        [string]$Method,
        [string]$Path,
        [object]$Body = $null,
        [string]$AccessToken = $null
    )

    $headers = @{ Accept = "application/json" }
    if ($AccessToken) { $headers.Authorization = "Bearer $AccessToken" }
    $request = @{ Method = $Method; Uri = "$GatewayUrl/api$Path"; Headers = $headers }
    if ($null -ne $Body) {
        $request.ContentType = "application/json"
        $request.Body = $Body | ConvertTo-Json -Depth 6 -Compress
    }
    return Invoke-RestMethod @request
}

function Register-And-Login {
    param([string]$Name)
    $email = "demo-$Name-$suffix@example.test"
    $registration = Invoke-Api POST "/auth/register" @{ email = $email; password = $password; nickname = "Demo $Name" }
    $login = Invoke-Api POST "/auth/login" @{ email = $email; password = $password }
    return @{ Email = $email; Id = $registration.data.id; Token = $login.data.accessToken }
}

$author = Register-And-Login "author"
$reader = Register-And-Login "reader"
$post = Invoke-Api POST "/posts" @{
    content = "This is a local demonstration check-in created at $suffix."
    anonymous = $false
    topics = @("Demo")
    emotionTags = @("HOPEFUL")
    imageFileIds = @()
} $author.Token

Invoke-Api PUT "/posts/$($post.data.id)/like" $null $reader.Token | Out-Null
Invoke-Api PUT "/users/$($author.Id)/follow" $null $reader.Token | Out-Null

[pscustomobject]@{
    authorEmail = $author.Email
    readerEmail = $reader.Email
    password = $password
    postId = $post.data.id
} | Format-List
