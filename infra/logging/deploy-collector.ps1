# 部署日志后端（Loki）与只读日志采集器（Fluent Bit）到本地 VMware 实验床虚拟机。
# 用法：
#   powershell -ExecutionPolicy Bypass -File infra/logging/deploy-collector.ps1
#   powershell -ExecutionPolicy Bypass -File infra/logging/deploy-collector.ps1 -Server lab@192.168.133.130
param(
    [string]$Server = 'lab@192.168.133.130',
    [string]$RemoteDir = '/home/lab/ops-logging'
)

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$collectorDir = Join-Path $root 'collector'

if (-not (Test-Path (Join-Path $collectorDir 'fluent-bit.conf'))) {
    throw "未找到采集器配置目录: $collectorDir"
}

Write-Host "[1/5] 检查 SSH 可达性: $Server"
& ssh -o BatchMode=yes -o ConnectTimeout=8 $Server 'echo ok'
if ($LASTEXITCODE -ne 0) {
    throw "SSH 不可达: $Server（虚拟机未启动或密钥不可用）"
}

Write-Host "[2/5] 上传配置到 $RemoteDir"
& ssh -o BatchMode=yes $Server "mkdir -p '$RemoteDir/collector'"
if ($LASTEXITCODE -ne 0) { throw '创建远程目录失败' }
& scp -q (Join-Path $root 'docker-compose.yml') (Join-Path $root 'loki-config.yml') "$($Server):$RemoteDir/"
if ($LASTEXITCODE -ne 0) { throw '上传 Loki 配置失败' }
foreach ($name in @('fluent-bit.conf', 'parsers.conf', 'docker-compose.collector.yml')) {
    & scp -q (Join-Path $collectorDir $name) "$($Server):$RemoteDir/collector/$name"
    if ($LASTEXITCODE -ne 0) { throw "上传失败: $name" }
}

Write-Host '[3/5] 启动 Loki'
& ssh -o BatchMode=yes $Server "cd '$RemoteDir' && docker compose -f docker-compose.yml up -d"
if ($LASTEXITCODE -ne 0) { throw '启动 Loki 失败（检查镜像拉取与内存）' }

Write-Host '[4/5] 启动采集器'
& ssh -o BatchMode=yes $Server "cd '$RemoteDir/collector' && docker compose -f docker-compose.collector.yml up -d"
if ($LASTEXITCODE -ne 0) { throw '启动采集器失败（检查镜像拉取）' }

Write-Host '[5/5] 容器状态与 Loki 就绪状态'
& ssh -o BatchMode=yes $Server "docker ps --filter name=ops-loki --filter name=ops-log-collector --format '{{.Names}} {{.Status}}'; wget -q -O - http://127.0.0.1:3100/ready"
