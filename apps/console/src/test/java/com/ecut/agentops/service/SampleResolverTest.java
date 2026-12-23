package com.ecut.agentops.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 样本解析的单元测试：按事故时间匹配取证样本目录。
 */
class SampleResolverTest {

    private Path makeSamples(Path root, String... dirNames) throws IOException {
        for (String name : dirNames) {
            Files.createDirectories(root.resolve(name));
        }
        return root;
    }

    @Test
    void matchesSampleWithinTolerance(@TempDir Path root) throws IOException {
        makeSamples(root, "incident_20261216_132117");
        SampleResolver resolver = new SampleResolver(root.toString());

        SampleResolver.Resolution resolution = resolver.resolve(LocalDateTime.of(2026, 12, 16, 13, 21, 17));
        assertTrue(resolution.found());
        assertEquals("incident_20261216_132117", resolution.sampleName());
    }

    @Test
    void rejectsSampleBeyondTolerance(@TempDir Path root) throws IOException {
        makeSamples(root, "incident_20261216_132117");
        SampleResolver resolver = new SampleResolver(root.toString());

        SampleResolver.Resolution resolution = resolver.resolve(LocalDateTime.of(2026, 12, 16, 14, 30, 0));
        assertFalse(resolution.found());
        assertTrue(resolution.reason().contains("未找到"), resolution.reason());
    }

    @Test
    void reportsMissingRootDirectory(@TempDir Path root) {
        SampleResolver resolver = new SampleResolver(root.resolve("absent").toString());
        SampleResolver.Resolution resolution = resolver.resolve(LocalDateTime.now());
        assertFalse(resolution.found());
        assertTrue(resolution.reason().contains("不存在"), resolution.reason());
    }

    @Test
    void ignoresDirectoriesWithoutTimestamp(@TempDir Path root) throws IOException {
        makeSamples(root, "random-dir");
        SampleResolver resolver = new SampleResolver(root.toString());
        assertTrue(resolver.sampleDirs().isEmpty());
    }

    @Test
    void matchesByLabelEventWindow(@TempDir Path root) throws IOException {
        Path dir = root.resolve("exp_20261214_230015_L3_cpu_product-service");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("label.json"),
                "{\"inject_time\":\"2026-12-14T23:00:25+08:00\",\"recover_time\":\"2026-12-14T23:01:48+08:00\"}");
        SampleResolver resolver = new SampleResolver(root.toString());

        // 落在恢复后 1 分钟内（容差 2 分钟）仍命中
        SampleResolver.Resolution hit = resolver.resolve(LocalDateTime.of(2026, 12, 14, 23, 2, 30));
        assertTrue(hit.found(), hit.reason());
        assertEquals("exp_20261214_230015_L3_cpu_product-service", hit.sampleName());

        // 明显超出事件窗口则未命中
        SampleResolver.Resolution miss = resolver.resolve(LocalDateTime.of(2026, 12, 14, 23, 30, 0));
        assertFalse(miss.found());
        assertTrue(miss.reason().contains("未找到"), miss.reason());
    }

    @Test
    void labelWindowWithOffsetIsNormalizedToSystemZone(@TempDir Path root) throws IOException {
        // label.json 里可能带 UTC 偏移：必须换算成本地时间再与事故时间比较
        Path dir = root.resolve("incident_20261216_132117");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("label.json"),
                "{\"inject_time\":\"2026-12-16T05:21:17Z\",\"recover_time\":\"2026-12-16T05:22:40Z\"}");
        SampleResolver resolver = new SampleResolver(root.toString());
        // 东八区本地时间 13:21:30 落在事件窗口内（若按字面 05:21 比较则会相差 8 小时）
        SampleResolver.Resolution hit = resolver.resolve(LocalDateTime.of(2026, 12, 16, 13, 21, 30));
        assertTrue(hit.found(), hit.reason());
        assertEquals("incident_20261216_132117", hit.sampleName());
    }

    @Test
    void matchesExpDirNameTimestampWithoutLabel(@TempDir Path root) throws IOException {
        makeSamples(root, "exp_20261214_230015_L3_cpu_product-service");
        SampleResolver resolver = new SampleResolver(root.toString());
        SampleResolver.Resolution resolution = resolver.resolve(LocalDateTime.of(2026, 12, 14, 23, 0, 30));
        assertTrue(resolution.found(), resolution.reason());
        assertEquals("exp_20261214_230015_L3_cpu_product-service", resolution.sampleName());
    }
}
