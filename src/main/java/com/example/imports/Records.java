package com.example.imports;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.sql.Date;
import java.time.*;
import java.util.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Component
class Records {
    private static final Logger log = LoggerFactory.getLogger(Records.class);
    private final JdbcTemplate db;
    private final ObjectMapper json;
    Records(JdbcTemplate db, ObjectMapper json) { this.db = db; this.json = json; }

    private static boolean validDate(String s) {
        try { return s.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") && LocalDate.parse(s).getYear() > 0; }
        catch (DateTimeException e) { return false; }
    }

    private static boolean valid(int i, String s) {
        return switch (i) {
            case 3 -> s.matches("[1-9][0-9]{10}");
            case 4 -> s.matches("[^@\\s]+@[^@.\\s]+(?:\\.[^@.\\s]+)+");
            case 5 -> s.matches("\\+?[0-9 ()-]*[0-9][0-9 ()-]*");
            case 6, 7 -> validDate(s);
            default -> true;
        };
    }

    void write(UUID id, List<? extends BatchConfig.Row> rows) throws Exception {
        List<Object[]> customers = new ArrayList<>(), errors = new ArrayList<>();
        var digest = MessageDigest.getInstance("SHA-256");
        for (var row : rows) {
            var f = row.fields();
            List<String> missing = new ArrayList<>(), invalid = new ArrayList<>();
            String other = null;
            if (f.size() != CsvSource.HEADER.size()) {
                other = "8 kolon bekleniyordu, " + f.size() + " kolon bulundu.";
            } else {
                for (int i = 0; i < f.size(); i++) {
                    if (f.get(i).isBlank()) missing.add(CsvSource.HEADER.get(i));
                    else if (!valid(i, f.get(i))) invalid.add(CsvSource.HEADER.get(i));
                }
            }
            String values = json.writeValueAsString(f);
            if (other != null || !missing.isEmpty() || !invalid.isEmpty()) {
                errors.add(new Object[]{id,row.line(),values,String.join(", ",missing),String.join(", ",invalid),other});
            } else {
                String hash = HexFormat.of().formatHex(digest.digest(values.getBytes(StandardCharsets.UTF_8)));
                customers.add(new Object[]{hash,f.get(0),f.get(1),f.get(2),f.get(3),f.get(4),f.get(5),
                        Date.valueOf(f.get(6)), Date.valueOf(f.get(7))});
            }
        }
        int inserted = Arrays.stream(db.batchUpdate("""
                INSERT INTO customers(record_hash,customer_id,first_name,last_name,national_id,email,phone,birth_date,created_date)
                VALUES (?,?,?,?,?,?,?,?,?) ON CONFLICT(record_hash) DO NOTHING
                """, customers)).sum();
        db.batchUpdate("""
                INSERT INTO import_errors(import_id,line,original_values,missing_fields,invalid_fields,other_error)
                VALUES (?,?,?::jsonb,?,?,?)
                """, errors);
        db.query("""
                UPDATE imports SET processed=processed+?,successful=successful+?,invalid=invalid+?,duplicates=duplicates+?
                WHERE id=? RETURNING processed,total
                """, rs -> {
                    logProgressAfterCommit(id, rs.getLong("processed"), rs.getLong("total"), rows.size());
                }, rows.size(), inserted, errors.size(), customers.size()-inserted, id);
    }

    private void logProgressAfterCommit(UUID id, long processed, long total, int chunkSize) {
        long percent = processed * 100 / total;
        long previousPercent = (processed - chunkSize) * 100 / total;
        if (percent == 100 || percent / 10 == previousPercent / 10) return;

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                log.info("İşlem ilerlemesi id={} ilerleme=%{} işlenen={} toplam={}", id, percent, processed, total);
            }
        });
    }
}
