package com.snapsort.summary;

import com.snapsort.common.BadRequestException;
import com.snapsort.common.Csv;
import com.snapsort.summary.SummaryRepository.CategoryTotal;
import com.snapsort.summary.SummaryRepository.MerchantTotal;
import com.snapsort.summary.SummaryRepository.MonthTotal;
import com.snapsort.summary.SummaryRepository.Totals;
import com.snapsort.user.CurrentUser;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class SummaryController {

    public record Summary(Totals totals, List<CategoryTotal> byCategory, List<MonthTotal> byMonth,
                          List<MerchantTotal> topMerchants) {
    }

    static final List<String> CSV_HEADER =
            Arrays.asList("date", "merchant", "item", "raw_text", "category", "quantity", "amount");

    private final SummaryRepository summary;

    public SummaryController(SummaryRepository summary) {
        this.summary = summary;
    }

    @GetMapping("/summary")
    @Transactional(readOnly = true)
    public Summary summary(@CurrentUser long userId,
                           @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate from,
                           @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate to) {
        checkRange(from, to);
        return new Summary(summary.totals(userId, from, to), summary.byCategory(userId, from, to),
                summary.byMonth(userId, from, to), summary.topMerchants(userId, from, to, 5));
    }

    @GetMapping(value = "/export.csv", produces = "text/csv")
    @Transactional(readOnly = true)
    public ResponseEntity<String> export(@CurrentUser long userId,
                                         @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate from,
                                         @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate to) {
        checkRange(from, to);
        StringBuilder csv = new StringBuilder(Csv.row(CSV_HEADER)).append('\n');
        summary.export(userId, from, to, r -> csv.append(Csv.row(Arrays.asList(
                r.date(), r.merchant(), r.item(), r.rawText(), r.category(),
                r.quantity() == null ? null : r.quantity().stripTrailingZeros().toPlainString(),
                r.amount()))).append('\n'));
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"snapsort-expenses.csv\"")
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .body(csv.toString());
    }

    private static void checkRange(LocalDate from, LocalDate to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new BadRequestException("'from' must be on or before 'to'");
        }
    }
}
