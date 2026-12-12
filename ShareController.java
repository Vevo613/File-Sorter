package com.example.upload;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@RestController
@RequestMapping("/api/share")
public class ShareController {

    private static final int MAX_FAILED = 5;

    private final Path uploadDir;
    private final Map<String, Share> shares = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();

    public ShareController(@Value("${app.upload-dir}") String dir) throws IOException {
        this.uploadDir = Paths.get(dir).toAbsolutePath().normalize();
        Files.createDirectories(this.uploadDir);
    }

    public static class CreateRequest {
        public String fileId;
        public Integer hours;
        public Integer maxDownloads;
        public String password;
    }

    static class Share {
        final String fileId;
        final long expires;
        final String salt;
        final String hash;
        int remaining;
        int failed;

        Share(String fileId, long expires, String salt, String hash, int remaining) {
            this.fileId = fileId;
            this.expires = expires;
            this.salt = salt;
            this.hash = hash;
            this.remaining = remaining;
        }
    }

    @PostMapping
    public ResponseEntity<?> create(@RequestBody CreateRequest req) {
        purgeExpired();

        if (req == null || req.fileId == null || req.fileId.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Choose a file."));
        }

        Path target = resolve(req.fileId);
        if (target == null || !Files.isRegularFile(target)) {
            return ResponseEntity.status(404).body(Map.of("error", "File not found."));
        }

        int hours = req.hours == null ? 24 : Math.max(1, Math.min(req.hours, 168));
        int limit = req.maxDownloads == null ? 0 : Math.max(0, Math.min(req.maxDownloads, 1000));

        String salt = null;
        String hash = null;
        if (req.password != null && !req.password.isEmpty()) {
            byte[] saltBytes = new byte[16];
            random.nextBytes(saltBytes);
            salt = Base64.getEncoder().encodeToString(saltBytes);
            hash = hash(salt, req.password);
        }

        byte[] raw = new byte[24];
        random.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);

        long expires = System.currentTimeMillis() + hours * 3600_000L;
        shares.put(token, new Share(req.fileId, expires, salt, hash, limit == 0 ? -1 : limit));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("token", token);
        body.put("expiresAt", expires);
        body.put("passwordProtected", hash != null);
        body.put("maxDownloads", limit);
        return ResponseEntity.ok(body);
    }

    @GetMapping("/{token}")
    public ResponseEntity<?> info(@PathVariable("token") String token) {
        Share share = find(token);
        if (share == null) {
            return gone();
        }

        Path target = resolve(share.fileId);
        if (target == null || !Files.isRegularFile(target)) {
            shares.remove(token);
            return gone();
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", displayName(share.fileId));
        body.put("size", target.toFile().length());
        body.put("expiresAt", share.expires);
        body.put("passwordProtected", share.hash != null);
        body.put("remaining", share.remaining);
        return ResponseEntity.ok(body);
    }

    @GetMapping("/{token}/download")
    public ResponseEntity<?> download(
            @PathVariable("token") String token,
            @RequestHeader(value = "X-Share-Password", required = false) String password)
            throws IOException {

        Share share = find(token);
        if (share == null) {
            return gone();
        }

        Path target = resolve(share.fileId);
        if (target == null || !Files.isRegularFile(target)) {
            shares.remove(token);
            return gone();
        }

        synchronized (share) {
            if (share.hash != null) {
                String given = password == null ? "" : URLDecoder.decode(password, StandardCharsets.UTF_8);
                boolean ok = MessageDigest.isEqual(
                        hash(share.salt, given).getBytes(StandardCharsets.UTF_8),
                        share.hash.getBytes(StandardCharsets.UTF_8));

                if (!ok) {
                    share.failed++;
                    if (share.failed >= MAX_FAILED) {
                        shares.remove(token);
                        return ResponseEntity.status(429)
                                .body(Map.of("error", "Too many wrong attempts. This link is now disabled."));
                    }
                    return ResponseEntity.status(401).body(Map.of("error", "Wrong password."));
                }
            }

            if (share.remaining == 0) {
                shares.remove(token);
                return gone();
            }
            if (share.remaining > 0) {
                share.remaining--;
                if (share.remaining == 0) {
                    shares.remove(token);
                }
            }
        }

        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(displayName(share.fileId))
                .build();

        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(Files.size(target))
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(new FileSystemResource(target));
    }

    @DeleteMapping("/{token}")
    public ResponseEntity<?> revoke(@PathVariable("token") String token) {
        shares.remove(token);
        return ResponseEntity.noContent().build();
    }

    private Share find(String token) {
        purgeExpired();
        return shares.get(token);
    }

    private void purgeExpired() {
        long now = System.currentTimeMillis();
        shares.values().removeIf(s -> s.expires < now);
    }

    private ResponseEntity<?> gone() {
        return ResponseEntity.status(404)
                .body(Map.of("error", "This link does not exist or has expired."));
    }

    private Path resolve(String id) {
        Path target = uploadDir.resolve(id).normalize();
        if (!target.startsWith(uploadDir) || target.equals(uploadDir)) {
            return null;
        }
        return target;
    }

    private String displayName(String id) {
        if (id.length() > 37 && id.charAt(36) == '_') {
            return id.substring(37);
        }
        return id;
    }

    private String hash(String salt, String password) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] out = digest.digest((salt + password).getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(out);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
