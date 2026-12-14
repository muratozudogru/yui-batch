package com.example.imports;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.slf4j.*;
import org.springframework.batch.core.*;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import jakarta.annotation.PreDestroy;

@Component
class Worker {
    private static final Logger log = LoggerFactory.getLogger(Worker.class);
    private final JdbcTemplate db;
    private final CsvSource files;
    private final JobLauncher launcher;
    private final Job job;
    private final ExecutorService pool;
    private final Semaphore slots;

    Worker(JdbcTemplate db, CsvSource files, JobLauncher launcher, Job job, @Value("${imports.concurrency}") int count) {
        this.db = db; this.files = files; this.launcher = launcher; this.job = job;
        slots = new Semaphore(count);
        pool = Executors.newFixedThreadPool(count);
    }

    @Scheduled(fixedDelay=300)
    void dispatch() {
        while (slots.tryAcquire()) {
            boolean submitted = false;
            try {
                var ids = db.queryForList("""
                        UPDATE imports SET status='Processing', started_at=coalesce(started_at,now())
                        WHERE id=(SELECT id FROM imports WHERE status='Pending' ORDER BY uploaded_at,id LIMIT 1 FOR UPDATE SKIP LOCKED)
                        RETURNING id
                        """, UUID.class);
                if (ids.isEmpty()) return;
                pool.submit(() -> {
                    try { process(ids.getFirst()); }
                    finally { slots.release(); }
                });
                submitted = true;
            } finally { if (!submitted) slots.release(); }
        }
    }

    private void process(UUID id) {
        log.info("İşlem başladı id={}",id);
        try {
            long total = files.inspect(id,true);
            db.update("UPDATE imports SET total=? WHERE id=?",total,id);
            var execution = launcher.run(job,new JobParametersBuilder().addString("id",id.toString()).toJobParameters());
            if (execution.getStatus()!=BatchStatus.COMPLETED)
                throw new IllegalStateException("Batch tamamlanamadı", execution.getAllFailureExceptions().stream().findFirst().orElse(null));
            db.update("""
                    UPDATE imports SET finished_at=now(),
                    status=CASE WHEN invalid=total THEN 'Failed' WHEN invalid>0 THEN 'Partially Completed' ELSE 'Completed' END,
                    reason=CASE WHEN invalid=total THEN 'Tüm kayıtlar hatalı' END WHERE id=?
                    """,id);
            log.info("İşlem tamamlandı id={} ilerleme=%100 toplam={}",id,total);
        } catch (IllegalArgumentException ex) {
            db.update("UPDATE imports SET status='Failed',reason=?,finished_at=now() WHERE id=?",ex.getMessage(),id);
            log.warn("Dosya reddedildi id={} durum=Failed neden={}", id, ex.getMessage());
        } catch (Exception ex) {
            log.error("İşlem durdu id={} hata={}",id,ex.getClass().getSimpleName());
            db.update("UPDATE imports SET status='Failed',reason='İşlem tamamlanamadı',finished_at=now() WHERE id=?",id);
        }
        try { Files.deleteIfExists(files.file(id)); }
        catch (java.io.IOException ex) { log.warn("CSV silinemedi id={}",id); }
    }

    @PreDestroy void stop() { pool.shutdown(); }
}
