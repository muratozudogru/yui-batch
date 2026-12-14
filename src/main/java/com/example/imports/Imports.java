package com.example.imports;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.*;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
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
    record UploadReceipt(UUID id) {}

    /** API contract for the JDBC column names returned by summary and history. */
    record ImportSummary(UUID id, String filename, String status, String reason, Long total,
                         long processed, long successful, long invalid, long duplicates,
                         java.time.OffsetDateTime uploaded_at, java.time.OffsetDateTime started_at,
                         java.time.OffsetDateTime finished_at) {}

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

    @Operation(summary = "Müşteri CSV dosyasını yükle", description = "UTF-8 CSV içeriğini gövdeye gönderin. Sonucu Location adresinden izleyin.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "text/csv", schema = @Schema(type = "string"),
                            examples = @ExampleObject(value = """
                                    Customer ID,First Name,Last Name,National ID,Email,Phone,Birth Date,Created Date
                                    00201,Ece,Çelik,90000000201,ece@example.com,+90000000201,1996-07-12,2026-12-03
                                    00202,Ömer,Güneş,90000000202,omer@example.com,+90000000202,1985-11-09,2026-12-03
                                    00201,Ece,Çelik,90000000201,ece@example.com,+90000000201,1996-07-12,2026-12-03
                                    00203,Nil,Ak,90000000203,,+90000000203,1991-04-15,2026-12-03
                                    """))),
            responses = {
                    @ApiResponse(responseCode = "202", description = "Dosya kuyruğa alındı",
                            headers = @io.swagger.v3.oas.annotations.headers.Header(name = "Location", description = "İşlem özeti adresi"),
                            content = @Content(mediaType = "application/json", schema = @Schema(implementation = UploadReceipt.class))),
                    @ApiResponse(responseCode = "400", description = "Yükleme kontrolü başarısız",
                            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ImportSummary.class))),
                    @ApiResponse(responseCode = "413", description = "Dosya boyutu sınırı aşıldı",
                            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ImportSummary.class))),
                    @ApiResponse(responseCode = "415", description = "İçerik türü text/csv olmalı", content = @Content)
            })
    @PostMapping(consumes="text/csv")
    ResponseEntity<?> upload(@Parameter(example = "02-karisik.csv") @RequestParam String filename, HttpServletRequest request) throws IOException {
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

    @Operation(summary = "İşlem durumunu ve sayaçları getir", responses = {
            @ApiResponse(responseCode = "200", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ImportSummary.class)), description = "İşlem özeti"),
            @ApiResponse(responseCode = "404", description = "İşlem bulunamadı", content = @Content)})
    @GetMapping("/{id}")
    Map<String,Object> summary(@PathVariable UUID id) {
        return db.queryForList("SELECT * FROM imports WHERE id=?",id).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @Operation(summary = "Yüklemeleri en yeniden eskiye listele", parameters = {
            @Parameter(name = "page", in = io.swagger.v3.oas.annotations.enums.ParameterIn.QUERY,
                    schema = @Schema(type = "integer", minimum = "1", defaultValue = "1")),
            @Parameter(name = "size", in = io.swagger.v3.oas.annotations.enums.ParameterIn.QUERY,
                    schema = @Schema(type = "integer", minimum = "1", maximum = "100", defaultValue = "50"))},
            responses = @ApiResponse(responseCode = "200", description = "Yükleme geçmişi", content = @Content(mediaType = "application/json",
                    array = @ArraySchema(schema = @Schema(implementation = ImportSummary.class)))))
    @GetMapping
    List<Map<String,Object>> history(@Parameter(hidden = true) @org.springframework.data.web.PageableDefault(size=50) org.springframework.data.domain.Pageable page) {
        return db.queryForList("SELECT * FROM imports ORDER BY uploaded_at DESC,id LIMIT ? OFFSET ?",page.getPageSize(),page.getOffset());
    }
}
