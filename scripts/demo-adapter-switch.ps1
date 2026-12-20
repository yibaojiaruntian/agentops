param(
    [string]$BaseUrl = 'http://localhost:8088',
    [string]$Service = 'gateway-service'
)

$ErrorActionPreference = 'Stop'

function Set-Route([string]$Adapter) {
    $b = @{ 'logs.search' = $Adapter } | ConvertTo-Json -Compress
    return Invoke-RestMethod -Method Put -Uri "$BaseUrl/api/connectors/routes" `
        -ContentType 'application/json; charset=utf-8' -Body ([System.Text.Encoding]::UTF8.GetBytes($b))
}

function Query-Logs {
    $b = @{ service = $Service; limit = 3 } | ConvertTo-Json -Compress
    $resp = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/agent/tools/query_logs" `
        -ContentType 'application/json; charset=utf-8' -Body ([System.Text.Encoding]::UTF8.GetBytes($b))
    $d = $resp.data
    $first = $null
    $last = $null
    if ($d.logs -and $d.logs.Count -gt 0) {
        $first = $d.logs[0].timestamp
        $last = $d.logs[$d.logs.Count - 1].timestamp
    }
    return [pscustomobject]@{
        source = $d.source
        mock = $d.mock
        logCount = if ($d.logs) { $d.logs.Count } else { 0 }
        matchCount = $d.matchCount
        truncated = $d.truncated
        firstTimestamp = $first
        lastTimestamp = $last
        error = $d.error
    }
}

$before = Query-Logs
$local = $null
try {
    Set-Route 'logfile' | Out-Null
    $local = Query-Logs
} finally {
    Set-Route 'ssh-log' | Out-Null
}
$after = Query-Logs

[pscustomobject]@{
    service = $Service
    defaultRoute = $before
    switchedToLogfile = $local
    restoredToSshLog = $after
} | ConvertTo-Json -Depth 6
