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
}
