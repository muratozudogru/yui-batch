package com.example.imports;

import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import com.fasterxml.jackson.databind.JsonNode;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

@org.springframework.test.annotation.DirtiesContext
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT)
class UploadFlowTest {
    static EmbeddedPostgres postgres;
    static Path uploads;
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry props) throws Exception {
        postgres=EmbeddedPostgres.builder().start();
        uploads=Files.createTempDirectory("import-test-");
        props.add("spring.datasource.url",()->postgres.getJdbcUrl("postgres","postgres"));
        props.add("spring.datasource.username",()->"postgres");
        props.add("spring.datasource.password",()->"");
        props.add("imports.directory",uploads::toString);
        props.add("imports.chunk-size",()->2);
        props.add("imports.max-records",()->20);
    }
    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate db;

    @Test
    void swaggerDescribesCsvUploadAndAllReportFormats() {
        var ui = http.getForEntity("/swagger-ui/index.html", String.class);
        assertThat(ui.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ui.getBody()).contains("swagger-ui-bundle.js");

        JsonNode spec = http.getForObject("/v3/api-docs", JsonNode.class);
        assertThat(spec.at("/info/title").asText()).isEqualTo("Customer Import Batch");
        JsonNode paths = spec.get("paths");
        JsonNode upload = paths.get("/imports").get("post");
        assertThat(upload.path("requestBody").path("content").has("text/csv")).isTrue();
        for (String code : List.of("202", "400", "413")) {
            assertThat(upload.get("responses").has(code)).as(code).isTrue();
        }
        JsonNode report = paths.get("/imports/{id}/errors").get("get");
        JsonNode formats = report.at("/responses/200/content");
        for (String format : List.of("application/json", "text/csv", "text/html")) {
            assertThat(formats.has(format)).as(format).isTrue();
        }
        assertThat(report.path("parameters").toString()).contains("type", "page", "size");
        assertThat(paths.get("/imports/{id}").has("get")).isTrue();
        assertThat(paths.get("/imports").has("get")).isTrue();
    }

    @Test void importsFourRowsAndReportsOnlyMissingEmail() {
        var header=new HttpHeaders();
        header.setContentType(MediaType.parseMediaType("text/csv;charset=UTF-8"));
        String csv="""
                Customer ID,First Name,Last Name,National ID,Email,Phone,Birth Date,Created Date
                001,Ada,Kaya,12345678901,ada@example.com,+905001111111,1990-02-01,2026-01-10
                002,Ece,Ak,23456789012,ece@example.com,+905002222222,1992-03-01,2026-01-10
                001,Ada,Kaya,12345678901,ada@example.com,+905001111111,1990-02-01,2026-01-10
                003,Can,Ay,34567890123,,+905003333333,1994-04-01,2026-01-10
                """;
        var upload=http.postForEntity("/imports?filename=test.csv",new HttpEntity<>(csv,header),JsonNode.class);
        assertThat(upload.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        String url=upload.getHeaders().getLocation().getPath();
        await().atMost(Duration.ofSeconds(25)).untilAsserted(()->{
            var result=http.getForObject(url,JsonNode.class);
            assertThat(result.get("status").asText()).isEqualTo("Partially Completed");
            for(var entry:Map.of("total",4,"processed",4,"successful",2,"duplicates",1,"invalid",1).entrySet())
                assertThat(result.get(entry.getKey()).asInt()).as(entry.getKey()).isEqualTo(entry.getValue());
        });
        var errors=http.getForObject(url+"/errors",JsonNode.class);
        assertThat(errors.size()).isOne();
        assertThat(errors.get(0).get("line").asInt()).isEqualTo(5);
        assertThat(errors.get(0).get("missingFields").asText()).isEqualTo("Email");
        assertThat(http.getForObject(url+"/errors?type=csv",String.class)).contains("003,Can,Ay").doesNotContain("001,Ada");
        assertThat(http.getForObject(url+"/errors?type=html",String.class)).contains("<td>Email</td>");
        assertThat(db.queryForList("select customer_id from customers order by customer_id",String.class))
                .containsExactly("001","002");
        await().until(()->Files.notExists(uploads.resolve(upload.getBody().get("id").asText()+".csv")));
    }
    @Test
    @org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
    void logsEachTenPercentAndFinishesAtOneHundred(org.springframework.boot.test.system.CapturedOutput output) {
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType("text/csv;charset=UTF-8"));
        String csv = String.join(",", CsvSource.HEADER) + "\n"
                + "LOG,Ada,Kaya,12345678901,,+905001111111,1990-02-01,2026-01-10\n".repeat(20);
        var response = http.postForEntity("/imports?filename=progress.csv", new HttpEntity<>(csv, headers), JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        String id = response.getBody().get("id").asText();
        await().atMost(Duration.ofSeconds(25)).untilAsserted(() -> {
            var progress = output.getOut().lines().filter(line -> line.contains("id=" + id + " ilerleme=")).toList();
            assertThat(progress).hasSize(10);
            for (int step = 1; step <= 9; step++) {
                assertThat(progress.get(step - 1)).contains("INFO", "ilerleme=%" + step * 10
                        + " işlenen=" + step * 2 + " toplam=20");
            }
            assertThat(progress.getLast()).contains("İşlem tamamlandı", "ilerleme=%100");
        });
        await().until(() -> Files.notExists(uploads.resolve(id + ".csv")));
    }

    @Test
    @org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
    void reportsLimitRejection(org.springframework.boot.test.system.CapturedOutput output) {
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType("text/csv;charset=UTF-8"));
        String csv = String.join(",", CsvSource.HEADER) + "\n"
                + "LIMIT,Ada,Kaya,12345678901,ada@example.com,+905001111111,1990-02-01,2026-01-10\n".repeat(21);
        var response = http.postForEntity("/imports?filename=limit.csv", new HttpEntity<>(csv, headers), JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        String id = response.getBody().get("id").asText();
        await().atMost(Duration.ofSeconds(25)).untilAsserted(() -> {
            var result = http.getForObject("/imports/" + id, JsonNode.class);
            assertThat(result.get("status").asText()).isEqualTo("Failed");
            assertThat(result.get("processed").asInt()).isZero();
            assertThat(result.get("successful").asInt()).isZero();
            assertThat(output.getOut()).contains("id=" + id + " durum=Failed neden=Kayıt sayısı sınırı aşıldı: 20");
        });
        assertThat(db.queryForObject("SELECT count(*) FROM customers WHERE customer_id='LIMIT'", Integer.class)).isZero();
        await().until(() -> Files.notExists(uploads.resolve(id + ".csv")));
    }

    @org.springframework.boot.test.context.TestConfiguration
    static class DatabaseLifecycle {
        @org.springframework.context.annotation.Bean(destroyMethod = "close")
        EmbeddedPostgres testPostgres() { return postgres; }
    }

    @AfterAll static void removeUploads() throws Exception {
        if (uploads != null) Files.deleteIfExists(uploads);
    }
}
