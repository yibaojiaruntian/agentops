# 导入 M2.5 种子数据（幂等，可重复执行）
#
# 为什么不直接用 `Get-Content seed.sql | mysql`：
# Windows PowerShell 5.1 的 $OutputEncoding 默认是 ASCII，管道传给原生程序时
# 全部非 ASCII 字符会被替换成 '?'，导致中文说明、证据描述在库里变成问号。
# 这里改用 mysql 客户端的 source 指令直接读文件，字符集由 --default-character-set 指定。

param(
    [string]$ConfigPath = (Resolve-Path (Join-Path $PSScriptRoot '../../../config/user.project.json')).Path
)

$ErrorActionPreference = 'Stop'

$seedFile = Join-Path $PSScriptRoot 'seed.sql'
if (-not (Test-Path $seedFile)) {
    Write-Host 'seed.sql 不存在，先运行：uv run python generate_seed_sql.py' -ForegroundColor Red
    exit 1
}

$cfg = Get-Content $ConfigPath -Raw | ConvertFrom-Json
$env:MYSQL_PWD = $cfg.mysql.password

$mysql = 'D:/MySQL/MySQL Server 8.0/bin/mysql.exe'
# mysql 客户端把反斜杠当转义符，source 的路径必须用正斜杠
$seedForMysql = $seedFile -replace '\\', '/'
$mysqlArgs = @('--default-character-set=utf8mb4', '-h', $cfg.mysql.host, '-P', $cfg.mysql.port, '-u', $cfg.mysql.username, $cfg.mysql.database, ('--execute=source ' + $seedForMysql))
& $mysql $mysqlArgs

if ($LASTEXITCODE -ne 0) {
    Write-Host ('导入失败，退出码 ' + $LASTEXITCODE) -ForegroundColor Red
    exit $LASTEXITCODE
}

Write-Host '种子数据导入完成（incident=4 / alert=4 / diagnosis_report=1 / evidence=8 / diagnosis_step=5）' -ForegroundColor Green
