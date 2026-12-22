# 部署数据面只读日志采集器（Fluent Bit）到服务器。
# 用法：
#   powershell -ExecutionPolicy Bypass -File infra/logging/deploy-collector.ps1
#   powershell -ExecutionPolicy Bypass -File infra/logging/deploy-collector.ps1 -Server root@<ip>
param(
    [string]$Server = 'root@118.31.111.236',
    [string]$RemoteDir = '/opt/agentops-log-collector'
)

$ErrorActionPreference = 'Stop'
$collectorDir = Join-Path $PSScriptRoot 'collector'

if (-not (Test-Path (Join-Path $collectorDir 'fluent-bit.conf'))) {
    throw "未找到采集器配置目录: $collectorDir"
}

Write-Host "[1/4] 检查 SSH 可达性: $Server"
& ssh -o BatchMode=yes -o ConnectTimeout=8 $Server 'echo ok'
if ($LASTEXITCODE -ne 0) {
    throw "SSH 不可达: $Server（服务器可能停机或公网 IP 已变化，请先更新地址）"
}

Write-Host "[2/4] 上传采集器配置到 $RemoteDir"
& ssh -o BatchMode=yes $Server "mkdir -p '$RemoteDir'"
if ($LASTEXITCODE -ne 0) { throw '创建远程目录失败' }
$files = @('fluent-bit.conf', 'parsers.conf', 'docker-compose.collector.yml')
Push-Location $collectorDir
try {
    foreach ($name in $files) {
        & scp -q $name "${Server}:$RemoteDir/$name"
        if ($LASTEXITCODE -ne 0) { throw "上传失败: $name" }
    }
} finally {
    Pop-Location
}

Write-Host '[3/4] 启动采集器容器'
& ssh -o BatchMode=yes $Server "cd '$RemoteDir' && docker compose -f docker-compose.collector.yml up -d"
if ($LASTEXITCODE -ne 0) { throw '启动采集器失败（检查服务器 docker compose 与镜像拉取）' }

Write-Host '[4/4] 容器状态与最近日志'
& ssh -o BatchMode=yes $Server "docker ps --filter name=ops-log-collector --format '{{.Names}} {{.Status}}'; docker logs --tail 30 ops-log-collector 2>&1"
