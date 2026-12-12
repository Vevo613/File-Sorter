package com.example.upload;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@RestController
@RequestMapping("/api/files")
public class FilesController {

    private static final Set<String> IMAGES = Set.of("jpg", "jpeg", "png", "gif", "webp", "bmp", "svg");
    private static final Set<String> DOCUMENTS = Set.of("pdf", "doc", "docx", "odt", "txt", "rtf", "xls", "xlsx", "ppt", "pptx", "csv");
    private static final Set<String> AUDIO = Set.of("mp3", "wav", "ogg", "flac", "m4a");
    private static final Set<String> VIDEO = Set.of("mp4", "mkv", "avi", "mov", "webm");
    private static final Set<String> ARCHIVES = Set.of("zip", "rar", "7z", "tar", "gz");
    private static final Set<String> ENCRYPTED = Set.of("enc");
    private static final Set<String> CODE = Set.of("java", "cpp", "c", "h", "py", "js", "html", "css", "json", "xml");

    private final Path uploadDir;

    public FilesController(@Value("${app.upload-dir}") String dir) throws IOException {
        this.uploadDir = Paths.get(dir).toAbsolutePath().normalize();
        Files.createDirectories(this.uploadDir);
    }

    @GetMapping
    public List<Map<String, Object>> list() throws IOException {
        try (Stream<Path> stream = Files.list(uploadDir)) {
            return stream
                    .filter(Files::isRegularFile)
                    .sorted(Comparator.comparingLong((Path p) -> p.toFile().lastModified()).reversed())
                    .map(this::describe)
                    .collect(Collectors.toList());
        }
    }

    @GetMapping("/{id}")
    public ResponseEntity<Resource> download(@PathVariable("id") String id) throws IOException {
        Path target = resolve(id);
        if (target == null || !Files.isRegularFile(target)) {
            return ResponseEntity.notFound().build();
        }

        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(displayName(id))
                .build();

        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(Files.size(target))
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(new FileSystemResource(target));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(@PathVariable("id") String id) throws IOException {
        Path target = resolve(id);
        if (target == null || !Files.isRegularFile(target)) {
            return ResponseEntity.status(404).body(Map.of("error", "File not found."));
        }

        Files.delete(target);
        return ResponseEntity.noContent().build();
    }

    private Path resolve(String id) {
        Path target = uploadDir.resolve(id).normalize();
        if (!target.startsWith(uploadDir) || target.equals(uploadDir)) {
            return null;
        }
        return target;
    }

    private Map<String, Object> describe(Path path) {
        String id = path.getFileName().toString();
        String name = displayName(id);

        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", id);
        item.put("name", name);
        item.put("category", category(name));
        item.put("size", path.toFile().length());
        item.put("modified", path.toFile().lastModified());
        return item;
    }

    private String displayName(String id) {
        if (id.length() > 37 && id.charAt(36) == '_') {
            return id.substring(37);
        }
        return id;
    }

    private String category(String name) {
        int dot = name.lastIndexOf('.');
        String ext = dot < 0 ? "" : name.substring(dot + 1).toLowerCase();

        if (ENCRYPTED.contains(ext)) return "Encrypted";
        if (IMAGES.contains(ext)) return "Images";
        if (DOCUMENTS.contains(ext)) return "Documents";
        if (AUDIO.contains(ext)) return "Audio";
        if (VIDEO.contains(ext)) return "Video";
        if (ARCHIVES.contains(ext)) return "Archives";
        if (CODE.contains(ext)) return "Code";
        return "Other";
    }
}
