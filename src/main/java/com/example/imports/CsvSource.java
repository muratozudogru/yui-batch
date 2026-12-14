package com.example.imports;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.apache.commons.csv.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class CsvSource {
    static final List<String> HEADER = List.of("Customer ID", "First Name", "Last Name", "National ID",
            "Email", "Phone", "Birth Date", "Created Date");
    final Path directory;
    private final long maxRecords;

    CsvSource(@Value("${imports.directory}") String directory, @Value("${imports.max-records}") long maxRecords) throws IOException {
        this.directory = Files.createDirectories(Path.of(directory).toAbsolutePath());
        this.maxRecords = maxRecords;
    }

    Path file(UUID id) { return directory.resolve(id + ".csv"); }

    CSVParser open(UUID id) throws IOException {
        var reader = Files.newBufferedReader(file(id), StandardCharsets.UTF_8);
        try {
            reader.mark(1);
            if (reader.read() != 0xfeff) reader.reset();
            return CSVFormat.RFC4180.parse(reader);
        } catch (IOException e) {
            reader.close();
            throw e;
        }
    }

    static void header(Iterator<CSVRecord> rows) {
        if (!rows.hasNext() || !rows.next().toList().equals(HEADER))
            throw new IllegalArgumentException("CSV başlığı beklenen şablonla uyuşmuyor");
    }

    long inspect(UUID id, boolean count) throws IOException {
        try (var parser = open(id)) {
            var rows = parser.iterator();
            header(rows);
            long total = 0;
            if (count) {
                while (rows.hasNext()) {
                    rows.next();
                    if (++total > maxRecords) throw new IllegalArgumentException("Kayıt sayısı sınırı aşıldı: " + maxRecords);
                }
                if (total == 0) throw new IllegalArgumentException("Dosyada müşteri kaydı bulunamadı");
            }
            return total;
        } catch (UncheckedIOException | java.nio.charset.CharacterCodingException e) {
            throw new IllegalArgumentException("CSV okunamadı: kodlama veya kayıt biçimi hatalı", e);
        }
    }
}
