package com.example.upload;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class UploadController {

    // The folder where files are saved
    private final Path uploadDir;

    public UploadController(@Value("${app.upload-dir}") String dir) throws IOException {
        this.uploadDir = Paths.get(dir).toAbsolutePath().normalize();
        Files.createDirectories(this.uploadDir);
    }

    // The web page sends the file to /api/upload
    @PostMapping("/upload")
    public ResponseEntity<?> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "description", required = false) String description)
            throws IOException {

        if (file.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "The file is empty."));
        }

        // Clean the file name: keep only the name, replace odd characters
        String original = file.getOriginalFilename() == null ? "file" : file.getOriginalFilename();
        original = original.replace("\\", "/");
        String safeName = original.substring(original.lastIndexOf('/') + 1)
                                  .replaceAll("[^a-zA-Z0-9._ -]", "_");
        if (safeName.isBlank()) {
            safeName = "file";
        }

        // Add a random ID so two files with the same name never overwrite each other
        String storedName = UUID.randomUUID() + "_" + safeName;
        Path target = uploadDir.resolve(storedName).normalize();

        // Safety check: never write outside the upload folder
        if (!target.startsWith(uploadDir)) {
            return ResponseEntity.badRequest().body(Map.of("error", "Invalid file name."));
        }

        try (InputStream in = file.getInputStream()) {
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }

        return ResponseEntity.ok(Map.of(
                "fileName", safeName,
                "storedAs", storedName,
                "size", file.getSize(),
                "description", description == null ? "" : description
        ));
    }

    // Runs when the file is bigger than the limit in application.properties
    @RestControllerAdvice
    static class UploadErrors {
        @ExceptionHandler(MaxUploadSizeExceededException.class)
        ResponseEntity<?> tooLarge() {
            return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                    .body(Map.of("error", "The file is larger than the 100 MB limit."));
        }
    }
}
