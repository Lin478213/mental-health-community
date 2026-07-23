param(
    [string]$GatewayUrl = "http://localhost:8088",
    [string]$Origin = "http://localhost:5173",
    [int]$HttpRequests = 100,
    [int]$WebSocketConnections = 8,
    [int]$MessageSamples = 20,
    [string]$OutputPath = ""
)

$ErrorActionPreference = "Stop"
$api = "$GatewayUrl/api"
$wsUrl = "$($GatewayUrl.Replace("http", "ws"))/api/ws"
$suffix = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
$password = "Baseline-123"
$ackHeader = "ack:auto"

function Get-P95([double[]]$values) {
    if ($values.Count -eq 0) { return $null }
    $sorted = @($values | Sort-Object)
    return [math]::Round($sorted[[math]::Ceiling($sorted.Count * 0.95) - 1], 2)
}

function New-BaselineUser([string]$name) {
    $body = @{ email = "$name-$suffix@example.com"; password = $password; nickname = $name } | ConvertTo-Json
    Invoke-RestMethod -Method Post -Uri "$api/auth/register" -ContentType "application/json" -Body $body | Out-Null
    $login = Invoke-RestMethod -Method Post -Uri "$api/auth/login" -ContentType "application/json" -Body $body
    return [pscustomobject]@{ Id = [long]$login.data.user.id; Token = [string]$login.data.accessToken }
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

function Open-Stomp([string]$token) {
    $socket = [System.Net.WebSockets.ClientWebSocket]::new()
    $socket.Options.SetRequestHeader("Origin", $Origin)
    [void]$socket.ConnectAsync([Uri]$wsUrl, [Threading.CancellationToken]::None).GetAwaiter().GetResult()
    Send-Stomp $socket "CONNECT`naccept-version:1.2`nheart-beat:0,0`nAuthorization:Bearer $token`n`n`0"
    if ((Receive-Stomp $socket 5000) -notmatch "CONNECTED") { throw "STOMP CONNECT failed" }
    return $socket
}

if ($HttpRequests -lt 1 -or $WebSocketConnections -lt 1 -or $MessageSamples -lt 1) {
    throw "HttpRequests, WebSocketConnections and MessageSamples must be positive"
}

$computer = Get-CimInstance Win32_ComputerSystem
$processor = Get-CimInstance Win32_Processor | Select-Object -First 1
$os = Get-CimInstance Win32_OperatingSystem
$machine = [pscustomobject]@{
    manufacturer = $computer.Manufacturer
    model = $computer.Model
    memoryGb = [math]::Round($computer.TotalPhysicalMemory / 1GB, 1)
    processor = $processor.Name
    logicalProcessors = $processor.NumberOfLogicalProcessors
    os = $os.Caption
    osVersion = $os.Version
}

$httpClient = [Net.Http.HttpClient]::new()
$httpTasks = [System.Collections.Generic.List[object]]::new()
for ($i = 0; $i -lt $HttpRequests; $i++) {
    $httpTasks.Add([pscustomobject]@{ started = [Diagnostics.Stopwatch]::GetTimestamp(); task = $httpClient.GetAsync("$api/actuator/health") })
}
[Threading.Tasks.Task]::WaitAll(@($httpTasks | ForEach-Object { $_.task }))
$httpLatencies = @($httpTasks | ForEach-Object {
    $response = $_.task.Result
    $elapsed = ([Diagnostics.Stopwatch]::GetTimestamp() - $_.started) * 1000.0 / [Diagnostics.Stopwatch]::Frequency
    $response.Dispose()
    $elapsed
})
$httpClient.Dispose()

$sender = $null
$receiver = $null
$heldSockets = [System.Collections.Generic.List[object]]::new()
$wsConnectLatencies = [System.Collections.Generic.List[double]]::new()
$wsAccepted = 0
$messageLatencies = [System.Collections.Generic.List[double]]::new()
try {
    $userA = New-BaselineUser "baseline-sender"
    $userB = New-BaselineUser "baseline-receiver"
    $request = Invoke-RestMethod -Method Post -Uri "$api/conversations/requests" `
        -Headers @{ Authorization = "Bearer $($userA.Token)" } -ContentType "application/json" `
        -Body (@{ recipientId = $userB.Id; greeting = "baseline" } | ConvertTo-Json)
    $conversation = Invoke-RestMethod -Method Post -Uri "$api/conversations/requests/$($request.data.id)/accept" `
        -Headers @{ Authorization = "Bearer $($userB.Token)" }
    $conversationId = [long]$conversation.data.id
    $sender = Open-Stomp $userA.Token
    $receiver = Open-Stomp $userB.Token
    Send-Stomp $sender "SUBSCRIBE`nid:sender`ndestination:/user/queue/messages`n$ackHeader`n`n`0"
    Send-Stomp $receiver "SUBSCRIBE`nid:receiver`ndestination:/user/queue/messages`n$ackHeader`n`n`0"
    Start-Sleep -Milliseconds 200

    # Establish message sockets before passive connections consume the gateway budget.
    for ($i = 0; $i -lt $WebSocketConnections; $i++) {
        $socket = [System.Net.WebSockets.ClientWebSocket]::new()
        $socket.Options.SetRequestHeader("Origin", $Origin)
        $started = [Diagnostics.Stopwatch]::GetTimestamp()
        try {
            [void]$socket.ConnectAsync([Uri]$wsUrl, [Threading.CancellationToken]::None).GetAwaiter().GetResult()
            $wsConnectLatencies.Add(([Diagnostics.Stopwatch]::GetTimestamp() - $started) * 1000.0 / [Diagnostics.Stopwatch]::Frequency)
            $heldSockets.Add($socket)
            $wsAccepted++
        } catch {
            $socket.Dispose()
        }
    }

    for ($i = 0; $i -lt $MessageSamples; $i++) {
        $clientMessageId = "baseline-$suffix-$i"
        $payload = @{ clientMessageId = $clientMessageId; content = "baseline-$i" } | ConvertTo-Json -Compress
        $length = [Text.Encoding]::UTF8.GetByteCount($payload)
        $started = [Diagnostics.Stopwatch]::GetTimestamp()
        Send-Stomp $sender "SEND`ndestination:/app/conversations/$conversationId/messages`ncontent-type:application/json`ncontent-length:$length`n`n$payload`0"
        $event = Receive-Stomp $receiver 10000
        if ($event -notmatch $clientMessageId) { throw "message sample was not delivered: $i" }
        $messageLatencies.Add(([Diagnostics.Stopwatch]::GetTimestamp() - $started) * 1000.0 / [Diagnostics.Stopwatch]::Frequency)
        [void](Receive-Stomp $sender 10000)
    }
} finally {
    if ($sender) { $sender.Dispose() }
    if ($receiver) { $receiver.Dispose() }
    foreach ($socket in $heldSockets) { $socket.Dispose() }
}

$report = [ordered]@{
    measuredAtUtc = [DateTime]::UtcNow.ToString("o")
    gateway = $GatewayUrl
    origin = $Origin
    machine = $machine
    http = [ordered]@{ requests = $HttpRequests; status = "health"; p95Ms = Get-P95 $httpLatencies; maxMs = [math]::Round(($httpLatencies | Measure-Object -Maximum).Maximum, 2) }
    websocket = [ordered]@{ requested = $WebSocketConnections; accepted = $wsAccepted; connectP95Ms = Get-P95 $wsConnectLatencies; note = "Gateway handshake limit is 10 requests/minute; increase only in an isolated load-test configuration." }
    messages = [ordered]@{ samples = $MessageSamples; p95Ms = Get-P95 $messageLatencies; maxMs = [math]::Round(($messageLatencies | Measure-Object -Maximum).Maximum, 2) }
}

if ([string]::IsNullOrWhiteSpace($OutputPath)) {
    $OutputPath = "target/q01-baseline-$suffix.json"
}
$parent = Split-Path -Parent $OutputPath
if ($parent) { New-Item -ItemType Directory -Force $parent | Out-Null }
$report | ConvertTo-Json -Depth 8 | Set-Content -Path $OutputPath -Encoding UTF8
$report | ConvertTo-Json -Depth 8
