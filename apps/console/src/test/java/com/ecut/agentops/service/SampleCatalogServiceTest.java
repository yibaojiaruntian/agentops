package com.ecut.agentops.service;

import com.ecut.agentops.config.ProjectConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 样本目录服务测试：五件套完整性、事件窗口与缺失根目录。 */
class SampleCatalogServiceTest {

    private ProjectConfig config(Path configDir, Path tmp, String evalRootsJson) throws IOException {
        Files.createDirectories(configDir);
        Files.writeString(configDir.resolve("project.template.json"),
                "{\"samples\":{\"evalRoots\":" + evalRootsJson + "}}");
        return new ProjectConfig(configDir);
    }

    private void writeFive(Path dir, boolean withLabel) throws IOException {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("metrics.csv"), "metric,service\n");
        Files.writeString(dir.resolve("traces.json"), "{}");
        Files.writeString(dir.resolve("docker_stats.csv"), "container\n");
        Files.writeString(dir.resolve("experiment.log"), "log\n");
        if (withLabel) {
            Files.writeString(dir.resolve("label.json"),
                    "{\"inject_time\":\"2026-12-14T23:00:25+08:00\",\"recover_time\":\"2026-12-14T23:01:48+08:00\",\"root_cause_service\":\"product-service\"}");
        }
    }

    @Test
    void listsCompleteAndIncompleteSamples(@TempDir Path tmp) throws IOException {
        Path root1 = tmp.resolve("batch1");
        writeFive(root1.resolve("exp_20261214_230015_L3_cpu_product-service"), true);
        writeFive(root1.resolve("exp_20261214_230208_L3_cpu_order-service"), false);
        ProjectConfig cfg = config(tmp.resolve("cfg"), tmp, "[\"" + root1.toString().replace("\\", "/") + "\"]");

        SampleCatalogService.CatalogView view = new SampleCatalogService(cfg).list();

        assertEquals(1, view.roots().size());
        assertTrue(view.missingRoots().isEmpty());
        assertEquals(2, view.samples().size());
        var first = view.samples().get(0);
        assertEquals("exp_20261214_230015_L3_cpu_product-service", first.name());
        assertTrue(first.complete());
        assertTrue(first.missingFiles().isEmpty());
        assertEquals("2026-12-14 23:00:25", first.windowStart());
        assertEquals("2026-12-14 23:01:48", first.windowEnd());

        var second = view.samples().get(1);
        assertFalse(second.complete());
        assertEquals(1, second.missingFiles().size());
        assertEquals("label.json", second.missingFiles().get(0));
    }

    @Test
    void reportsMissingRoots(@TempDir Path tmp) throws IOException {
        String absent = tmp.resolve("absent").toString().replace("\\", "/");
        ProjectConfig cfg = config(tmp.resolve("cfg"), tmp, "[\"" + absent + "\"]");
        SampleCatalogService.CatalogView view = new SampleCatalogService(cfg).list();
        assertTrue(view.samples().isEmpty());
        assertEquals(1, view.missingRoots().size());
    }
}
