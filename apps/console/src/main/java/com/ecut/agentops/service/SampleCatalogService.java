package com.ecut.agentops.service;

import com.ecut.agentops.config.ProjectConfig;
import com.ecut.agentops.web.dto.Dto;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 评测样本目录（规格 7.2 GET /api/samples）：只读列出配置根目录下的样本、
 * 五件套完整性与事件窗口；不返回 label.json 的根因标注内容。
 */
@Service
public class SampleCatalogService {

    /** 评测样本五件套。 */
    public static final List<String> REQUIRED_FILES = List.of(
            "metrics.csv", "traces.json", "docker_stats.csv", "experiment.log", "label.json");

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ProjectConfig projectConfig;

    public SampleCatalogService(ProjectConfig projectConfig) {
        this.projectConfig = projectConfig;
    }

    public record SampleView(
            String name,
            String root,
            boolean complete,
            List<String> missingFiles,
            String windowStart,
            String windowEnd
    ) {
    }

    public record CatalogView(
            List<String> roots,
            List<String> missingRoots,
            List<SampleView> samples
    ) {
    }

    public CatalogView list() {
        List<String> roots = projectConfig.list("samples.evalRoots");
        List<String> missingRoots = new ArrayList<>();
        List<SampleView> samples = new ArrayList<>();
        for (String root : roots) {
            Path rootPath = Path.of(root);
            if (!Files.isDirectory(rootPath)) {
                missingRoots.add(root);
                continue;
            }
            List<Path> dirs = new ArrayList<>();
            try (var stream = Files.list(rootPath)) {
                stream.filter(Files::isDirectory).forEach(dirs::add);
            } catch (Exception e) {
                missingRoots.add(root);
                continue;
            }
            dirs.sort(Comparator.comparing(p -> p.getFileName().toString()));
            for (Path dir : dirs) {
                List<String> missing = new ArrayList<>();
                for (String file : REQUIRED_FILES) {
                    if (!Files.isRegularFile(dir.resolve(file))) {
                        missing.add(file);
                    }
                }
                LocalDateTime[] window = readWindow(dir);
                samples.add(new SampleView(
                        dir.getFileName().toString(),
                        root,
                        missing.isEmpty(),
                        missing,
                        window == null ? null : Dto.fmt(window[0]),
                        window == null ? null : Dto.fmt(window[1])));
            }
        }
        return new CatalogView(roots, missingRoots, samples);
    }

    private LocalDateTime[] readWindow(Path dir) {
        Path label = dir.resolve("label.json");
        if (!Files.isRegularFile(label)) {
            return null;
        }
        try {
            JsonNode node = MAPPER.readTree(Files.readString(label));
            LocalDateTime start = SampleResolver.parseIsoTime(node.path("inject_time").asText(null));
            LocalDateTime end = SampleResolver.parseIsoTime(node.path("recover_time").asText(null));
            if (start == null || end == null || end.isBefore(start)) {
                return null;
            }
            return new LocalDateTime[]{start, end};
        } catch (Exception e) {
            return null;
        }
    }
}
