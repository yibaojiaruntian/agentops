-- 迁移：连接器实例地址从旧服务器/宿主本地改为 VMware 实验床虚拟机（2026-12-26）
-- 背景：观测面（Prometheus / Alertmanager）与日志后端（Loki）已整体迁入本地 VMware 实验床虚拟机
--       lab@192.168.133.130，宿主不再跑 Docker Desktop，旧的 127.0.0.1:19090 / 127.0.0.1:13100
--       与旧公网服务器 root@118.31.111.236 均不可用。
-- 影响：全部组织的内置连接器实例（org_id 1/6/9/10/11）。
-- 回滚：把下面的地址改回原值即可（原值已在注释中逐条记录）。

-- Prometheus 指标：旧 127.0.0.1:19090（宿主隧道，已下线）→ VM 数据面 Prometheus 9090
UPDATE connector SET config = '{"baseUrl":"http://192.168.133.130:9090"}'
WHERE adapter_type = 'prometheus';

-- Loki 日志 / 调用链重建：旧 127.0.0.1:13100（宿主 Docker Desktop Loki）→ VM 内 Loki 3100
UPDATE connector SET config = '{"baseUrl":"http://192.168.133.130:3100"}'
WHERE adapter_type IN ('loki', 'log-trace');

-- 容器状态 / 部署历史：旧 root@118.31.111.236 → lab@192.168.133.130
UPDATE connector SET config = '{"sshTarget":"lab@192.168.133.130"}'
WHERE adapter_type IN ('docker-state', 'docker-deploy');

-- 远程日志检索：旧 root@118.31.111.236 + /opt/cascade-fault-lab/logs → VM 同路径
UPDATE connector SET config = '{"sshTarget":"lab@192.168.133.130","remoteRoot":"/opt/cascade-fault-lab/logs"}'
WHERE adapter_type = 'ssh-log';
