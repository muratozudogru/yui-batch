package com.example.imports;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.*;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.io.*;
import java.util.*;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.csv.*;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.HtmlUtils;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

@RestController
class Errors {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final Imports imports;
    Errors(JdbcTemplate db,ObjectMapper json,Imports imports) { this.db=db; this.json=json; this.imports=imports; }

    record ErrorRow(long line,List<String> fields,String missingFields,String invalidFields,String otherError,String originalLine) {
        List<String> columns() {
            List<String> result = new ArrayList<>();
            result.add(Long.toString(line));
            result.addAll(fields.size()==8 ? fields : Collections.nCopies(8,""));
            Collections.addAll(result,missingFields,invalidFields,otherError,originalLine);
            return result;
        }
    }

    private List<ErrorRow> read(UUID id,long after,long offset,int size) {
        return db.query("""
                SELECT * FROM import_errors WHERE import_id=? AND line>? ORDER BY line LIMIT ? OFFSET ?
                """,(rs,n)->{
            try {
                List<String> values = json.readValue(rs.getString("original_values"),new TypeReference<>(){});
                return new ErrorRow(rs.getLong("line"),values,rs.getString("missing_fields"),rs.getString("invalid_fields"),
                        rs.getString("other_error"),rs.getString("original_line"));
            } catch (IOException e) { throw new UncheckedIOException(e); }
        }, id,after,size,offset);
    }

    private List<String> header() {
        List<String> header = new ArrayList<>(List.of("Satır numarası"));
        header.addAll(CsvSource.HEADER);
        Collections.addAll(header,"Eksik alanlar","Yanlış formatlı alanlar","Diğer hata","Orijinal satır");
        return header;
    }

    @io.swagger.v3.oas.annotations.Hidden
    @GetMapping(value="/imports/{id}/errors",params="type=csv")
    ResponseEntity<StreamingResponseBody> csv(@PathVariable UUID id) {
        imports.summary(id);
            StreamingResponseBody body = out -> {
                try (var csv = new CSVPrinter(new OutputStreamWriter(out, java.nio.charset.StandardCharsets.UTF_8),CSVFormat.RFC4180)) {
                    csv.printRecord(header());
                    long after=0;
                    while (true) {
                        var rows=read(id,after,0,500);
                        if (rows.isEmpty()) break;
                        for(var row:rows) csv.printRecord(row.columns());
                        after=rows.getLast().line();
                    }
                }
            };
        return ResponseEntity.ok().header("Content-Disposition","attachment; filename=errors.csv").contentType(MediaType.parseMediaType("text/csv;charset=UTF-8")).body(body);
    }

    @Operation(summary = "Hatalı kayıtları getir", description = "type biçimi belirler. JSON ve HTML sayfalıdır. CSV tüm hatalı satırları içerir.",
            parameters = {@Parameter(name = "page", in = io.swagger.v3.oas.annotations.enums.ParameterIn.QUERY,
                    schema = @Schema(type = "integer", minimum = "1", defaultValue = "1")),
            @Parameter(name = "size", in = io.swagger.v3.oas.annotations.enums.ParameterIn.QUERY,
                    schema = @Schema(type = "integer", minimum = "1", maximum = "100", defaultValue = "50"))}, responses = {
                    @ApiResponse(responseCode = "200", description = "Seçilen biçimde hata raporu", content = {
                            @Content(mediaType = "application/json", array = @ArraySchema(schema = @Schema(implementation = ErrorRow.class))),
                            @Content(mediaType = "text/html", schema = @Schema(type = "string")),
                            @Content(mediaType = "text/csv", schema = @Schema(type = "string"))}),
                    @ApiResponse(responseCode = "400", description = "Geçersiz type", content = @Content),
                    @ApiResponse(responseCode = "404", description = "İşlem bulunamadı", content = @Content)})
    @GetMapping("/imports/{id}/errors")
    ResponseEntity<?> errors(@PathVariable UUID id,@Parameter(schema = @Schema(allowableValues = {"json", "html", "csv"})) @RequestParam(defaultValue="json") String type,
                             @Parameter(hidden = true) @PageableDefault(size=50) Pageable page) throws IOException {
        imports.summary(id);
        var rows=read(id,0,page.getOffset(),page.getPageSize());
        if (type.equals("json")) return ResponseEntity.ok(rows);
        if (!type.equals("html")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var html=new StringBuilder("<!doctype html><meta charset=utf-8><title>Hata raporu</title><table><thead><tr>");
        for(String h:header()) html.append("<th>").append(h).append("</th>");
        html.append("</tr></thead><tbody>");
        for(var row:rows) {
            html.append("<tr>");
            for(String s:row.columns()) html.append("<td>").append(HtmlUtils.htmlEscape(Objects.toString(s,""))).append("</td>");
            html.append("</tr>");
        }
        return ResponseEntity.ok().contentType(MediaType.TEXT_HTML).body(html.append("</tbody></table>").toString());
    }
}
