package com.ecut.agentops.service;

import java.util.List;

/** 取证命令执行器抽象：ssh 抓取与 scp 回传都经此接口，便于测试注入假实现。 */
public interface CaptureCommandRunner {

    /** 命令执行结果：退出码（超时/无法执行时为 -1）与合并后的输出。 */
    record Result(int exitCode, String output) {
    }

    /** 执行命令并等待结束；不抛出异常，失败通过退出码与输出表达。 */
    Result run(List<String> command, int timeoutSeconds);
}
