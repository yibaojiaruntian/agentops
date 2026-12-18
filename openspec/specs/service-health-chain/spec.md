# service-health-chain Specification

## Purpose
定义 AgentOps 三端服务的最小可运行契约：各端能独立启动、暴露健康检查、通过代理互通，为后续事故域、连接器、诊断引擎与前端页面提供稳定的启动与探活基线。

## Requirements

### Requirement: 服务端口与启动约定
系统 SHALL 使用固定本地端口：Java 控制台 8088、Python 诊断引擎 8000、Vue 前端开发服务器 5173；三端 MUST 可分别独立启动。

#### Scenario: 各端独立启动
- **WHEN** 分别启动 Java、Python 与前端开发服务器
- **THEN** 三个端口均能响应各自健康检查或页面请求

### Requirement: 前端代理到 Java 后端
前端开发服务器 SHALL 将 `/api` 前缀请求代理到 Java 控制台（8088），使前端代码不出现硬编码的后端地址。

#### Scenario: 前端经代理访问健康检查
- **WHEN** 浏览器请求 `http://localhost:5173/api/health`
- **THEN** 请求被代理到 Java 8088 并返回统一响应体

### Requirement: 前端壳层路由与导航
前端 SHALL 提供基于 Vue Router 的壳层：左侧导航 + 主区域，至少包含事故列表、连接器、通知记录三个路由占位页，并应用 Element Plus 暗色主题基础。

#### Scenario: 路由切换
- **WHEN** 点击左侧导航中的连接器项
- **THEN** 主区域显示连接器占位页且 URL 路由变化
