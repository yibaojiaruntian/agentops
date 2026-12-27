# 启动 agentops 诊断引擎（FastAPI，端口 8000），后台独立进程，日志写 agent.out.log / agent.err.log。
# 不调用大模型：只有收到 /diagnose 请求才会产生模型费用。
param(
    [string]$Root = 'D:/graduation thesis/agentops',
    [int]$Port = 8000
)

$ErrorActionPreference = 'Stop'
$agentDir = Join-Path $Root 'apps/agent'
$venvPython = Join-Path $agentDir '.venv/Scripts/python.exe'
Set-Location $agentDir

$existing = Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue
if ($existing) {
    Write-Host "$Port 已被占用 (pid=$($existing[0].OwningProcess))，先不启动"
    exit 0
}

$env:AGENTOPS_CONFIG = Join-Path $Root 'config/user.project.json'
$env:PYTHONPATH = Join-Path $agentDir 'src'

if (Test-Path $venvPython) {
    $exe = $venvPython
    $exeArgs = @('-m', 'uvicorn', 'agentops_agent.main:app', '--host', '127.0.0.1', '--port', "$Port")
} else {
    $exe = 'C:/Users/况一炜/.local/bin/uv.exe'
    $exeArgs = @('run', 'uvicorn', 'agentops_agent.main:app', '--host', '127.0.0.1', '--port', "$Port")
}

$outLog = Join-Path $agentDir 'agent.out.log'
$errLog = Join-Path $agentDir 'agent.err.log'
$p = Start-Process -FilePath $exe -WindowStyle Hidden -ArgumentList $exeArgs -WorkingDirectory $agentDir -RedirectStandardOutput $outLog -RedirectStandardError $errLog -PassThru
Write-Host "已启动 agentops 诊断引擎 pid=$($p.Id) port=$Port"
