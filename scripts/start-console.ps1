# 启动 agentops 控制台（Spring Boot，端口 8088），后台独立进程，日志写 console.out.log / console.err.log。
param(
    [string]$Java = 'C:/Program Files/Java/jdk-17/bin/java.exe',
    [string]$Root = 'D:/graduation thesis/agentops'
)

$ErrorActionPreference = 'Stop'
$target = Join-Path $Root 'apps/console/target'
if (-not (Test-Path (Join-Path $target 'agentops-console-0.1.0.jar'))) { throw '未找到 agentops-console-0.1.0.jar' }

Set-Location $target

$existing = Get-NetTCPConnection -State Listen -LocalPort 8088 -ErrorAction SilentlyContinue
if ($existing) {
    Write-Host "8088 已被占用 (pid=$($existing[0].OwningProcess))，先不启动"
    exit 0
}

$q = [char]34
$argString = "-jar agentops-console-0.1.0.jar --agentops.config=$q$Root/config/user.project.json$q --server.port=8088"
$outLog = Join-Path $target 'console.out.log'
$errLog = Join-Path $target 'console.err.log'
$p = Start-Process -FilePath $Java -WindowStyle Hidden -ArgumentList $argString -WorkingDirectory $target -RedirectStandardOutput $outLog -RedirectStandardError $errLog -PassThru
Write-Host "已启动 agentops 控制台 pid=$($p.Id)"
