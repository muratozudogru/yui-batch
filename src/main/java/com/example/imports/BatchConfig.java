package com.example.imports;

import java.util.*;
import org.apache.commons.csv.*;
import org.springframework.batch.core.*;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.item.support.AbstractItemCountingItemStreamItemReader;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration
class BatchConfig {
    record Row(long line, List<String> fields) {}

    static class Reader extends AbstractItemCountingItemStreamItemReader<Row> {
        private final CsvSource files;
        private final UUID id;
        private CSVParser parser;
        private Iterator<CSVRecord> records;

        Reader(CsvSource files, UUID id) {
            this.files = files;
            this.id = id;
            setName("customersCsv");
        }
        protected void doOpen() throws Exception {
            parser = files.open(id);
            records = parser.iterator();
            CsvSource.header(records);
        }
        protected Row doRead() {
            long line = parser.getCurrentLineNumber() + 1;
            return records.hasNext() ? new Row(line, records.next().toList()) : null;
        }
        protected void doClose() throws Exception { if (parser != null) parser.close(); }
    }

    @Bean @StepScope
    Reader reader(CsvSource files, @Value("#{jobParameters['id']}") String id) {
        return new Reader(files, UUID.fromString(id));
    }

    @Bean
    Job customerImport(JobRepository repository, PlatformTransactionManager tx, Reader reader,
                       Records records, @Value("${imports.chunk-size}") int size) {
        Step step = new StepBuilder("writeCustomers", repository).<Row, Row>chunk(size, tx)
                .reader(reader).writer(chunk -> {
                    var execution = org.springframework.batch.core.scope.context.StepSynchronizationManager.getContext().getStepExecution();
                    records.write(UUID.fromString(execution.getJobParameters().getString("id")), chunk.getItems());
                }).build();
        return new JobBuilder("customerImport", repository).start(step).build();
    }
}
