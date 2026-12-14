package com.example.imports;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import jakarta.servlet.http.HttpServletRequest;

@RestController
@RequestMapping("/imports")
class Imports {
    private final CsvSource files;
    private final JdbcTemplate db;
    private final long limit;
    private final boolean countOnUpload;
    Imports(CsvSource files, JdbcTemplate db, @Value("${imports.max-bytes}") long limit,
            @Value("${imports.record-count-check}") String countMode) {
        this.files = files;
        this.db = db;
        this.limit = limit;
        this.countOnUpload = switch (countMode) {
            case "on-upload" -> true;
            case "background" -> false;
            default -> throw new IllegalArgumentException("Invalid record-count-check");
        };
    }

    @PostMapping(consumes="text/csv")
    ResponseEntity<?> upload(@RequestParam String filename, HttpServletRequest request) throws IOException {
        UUID id = UUID.randomUUID();
        try {
            try (var out = Files.newOutputStream(files.file(id), StandardOpenOption.CREATE_NEW)) {
                var in = request.getInputStream();
                byte[] buffer = new byte[65536];
                long bytes = 0;
                int n;
                while ((n = in.read(buffer)) != -1) {
                    bytes += n;
                    if (bytes > limit) throw new SizeExceeded();
                    out.write(buffer,0,n);
                }
            }
            files.inspect(id,countOnUpload);
            db.update("INSERT INTO imports(id,filename,status) VALUES (?,?,'Pending')",id,filename);
        } catch (IllegalArgumentException ex) {
            db.update("INSERT INTO imports(id,filename,status,reason,finished_at) VALUES (?,?,'Failed',?,now())",
                    id, filename, ex.getMessage());
            Files.deleteIfExists(files.file(id));
            return ResponseEntity.status(ex instanceof SizeExceeded ? 413 : 400).body(summary(id));
        } catch (IOException ex) {
            Files.deleteIfExists(files.file(id));
            throw ex;
        }
        return ResponseEntity.accepted().location(java.net.URI.create("/imports/"+id)).body(Map.of("id",id));
    }

    private static class SizeExceeded extends IllegalArgumentException {
        SizeExceeded() { super("Dosya boyutu sınırı aşıldı"); }
    }

    @GetMapping("/{id}")
    Map<String,Object> summary(@PathVariable UUID id) {
        return db.queryForList("SELECT * FROM imports WHERE id=?",id).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @GetMapping
    List<Map<String,Object>> history(@org.springframework.data.web.PageableDefault(size=50) org.springframework.data.domain.Pageable page) {
        return db.queryForList("SELECT * FROM imports ORDER BY uploaded_at DESC,id LIMIT ? OFFSET ?",page.getPageSize(),page.getOffset());
    }
}
