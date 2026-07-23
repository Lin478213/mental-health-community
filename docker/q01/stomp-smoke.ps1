param(
    [string]$GatewayUrl = "http://localhost:8088",
    [string]$Origin = "http://localhost:5173"
)

$ErrorActionPreference = "Stop"
$api = "$GatewayUrl/api"
$suffix = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
$password = "Stomp-Smoke-123"
$ackHeader = "ack:auto"

function New-SmokeUser([string]$name) {
    $body = @{ email = "$name-$suffix@example.com"; password = $password; nickname = $name } | ConvertTo-Json
    Invoke-RestMethod -Method Post -Uri "$api/auth/register" -ContentType "application/json" -Body $body | Out-Null
    $login = Invoke-RestMethod -Method Post -Uri "$api/auth/login" -ContentType "application/json" -Body $body
    return [pscustomobject]@{
        Id = [long]$login.data.user.id
        Token = [string]$login.data.accessToken
    }
}

function Open-Stomp([string]$token) {
    $socket = [System.Net.WebSockets.ClientWebSocket]::new()
    $socket.Options.SetRequestHeader("Origin", $Origin)
    [void]$socket.ConnectAsync([Uri]"$($GatewayUrl.Replace("http", "ws"))/api/ws",
        [Threading.CancellationToken]::None).GetAwaiter().GetResult()
    $frame = "CONNECT`naccept-version:1.2`nheart-beat:0,0`nAuthorization:Bearer $token`n`n`0"
    Send-Stomp $socket $frame
    $connected = Receive-Stomp $socket 5000
    if ($connected -notmatch "CONNECTED") { throw "STOMP CONNECT failed: $connected" }
    return $socket
}

function Send-Stomp($socket, [string]$frame) {
    $bytes = [Text.Encoding]::UTF8.GetBytes($frame)
    [void]$socket.SendAsync([ArraySegment[byte]]::new($bytes),
        [System.Net.WebSockets.WebSocketMessageType]::Text, $true,
        [Threading.CancellationToken]::None).GetAwaiter().GetResult()
}

function Receive-Stomp($socket, [int]$timeoutMs) {
    $cts = [Threading.CancellationTokenSource]::new($timeoutMs)
    try {
        $buffer = [byte[]]::new(16384)
        $result = $socket.ReceiveAsync([ArraySegment[byte]]::new($buffer), $cts.Token).GetAwaiter().GetResult()
        return [Text.Encoding]::UTF8.GetString($buffer, 0, $result.Count)
    } finally {
        $cts.Dispose()
    }
}

function Assert-BlockedOrigin {
    $socket = [System.Net.WebSockets.ClientWebSocket]::new()
    $socket.Options.SetRequestHeader("Origin", "http://evil.test")
    try {
        [void]$socket.ConnectAsync([Uri]"$($GatewayUrl.Replace("http", "ws"))/api/ws",
            [Threading.CancellationToken]::None).GetAwaiter().GetResult()
        throw "Untrusted Origin unexpectedly established a WebSocket"
    } catch {
        if ($_.Exception.Message -notmatch "403|101 was expected") { throw }
    } finally {
        $socket.Dispose()
    }
}

Assert-BlockedOrigin
$sender = New-SmokeUser "stomp-sender"
$receiver = New-SmokeUser "stomp-receiver"
$requestBody = @{ recipientId = $receiver.Id; greeting = "smoke" } | ConvertTo-Json
$request = Invoke-RestMethod -Method Post -Uri "$api/conversations/requests" `
    -Headers @{ Authorization = "Bearer $($sender.Token)" } `
    -ContentType "application/json" -Body $requestBody
$conversation = Invoke-RestMethod -Method Post -Uri "$api/conversations/requests/$($request.data.id)/accept" `
    -Headers @{ Authorization = "Bearer $($receiver.Token)" }
$conversationId = [long]$conversation.data.id

$senderSocket = Open-Stomp $sender.Token
$receiverSocket = Open-Stomp $receiver.Token
try {
    Send-Stomp $senderSocket "SUBSCRIBE`nid:sender`ndestination:/user/queue/messages`n$ackHeader`n`n`0"
    Send-Stomp $receiverSocket "SUBSCRIBE`nid:receiver`ndestination:/user/queue/messages`n$ackHeader`n`n`0"
    Start-Sleep -Milliseconds 200

    $clientMessageId = "stomp-$suffix"
    $payload = @{ clientMessageId = $clientMessageId; content = "Q-01 STOMP smoke" } | ConvertTo-Json -Compress
    $length = [Text.Encoding]::UTF8.GetByteCount($payload)
    Send-Stomp $senderSocket "SEND`ndestination:/app/conversations/$conversationId/messages`ncontent-type:application/json`ncontent-length:$length`n`n$payload`0"
    $senderEvent = Receive-Stomp $senderSocket 5000
    $receiverEvent = Receive-Stomp $receiverSocket 5000
    if ($senderEvent -notmatch $clientMessageId -or $receiverEvent -notmatch $clientMessageId) {
        throw "STOMP message was not delivered to both participants"
    }
    Write-Output "STOMP smoke passed: Origin=blocked, CONNECT=authenticated, SUBSCRIBE=allowed, SEND=delivered"
} finally {
    $senderSocket.Dispose()
    $receiverSocket.Dispose()
}
