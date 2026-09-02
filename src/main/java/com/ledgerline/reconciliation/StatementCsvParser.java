package com.ledgerline.reconciliation;

import com.ledgerline.common.LedgerlineException;
import com.opencsv.CSVReader;
import com.opencsv.exceptions.CsvValidationException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Parses a counterparty statement CSV with header
 * {@code trade_ref,instrument,side,quantity,price,settlement_date}
 * (date as ISO-8601 yyyy-MM-dd) into {@link StatementLine}s.
 */
@Component
public class StatementCsvParser {

    public List<StatementLine> parse(InputStream inputStream) {
        List<StatementLine> lines = new ArrayList<>();
        try (CSVReader reader = new CSVReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
            String[] header = reader.readNext();
            if (header == null) {
                return lines;
            }
            String[] row;
            int rowNum = 1;
            while ((row = reader.readNext()) != null) {
                rowNum++;
                if (row.length == 1 && row[0].isBlank()) {
                    continue;
                }
                try {
                    lines.add(new StatementLine(
                            row[0].trim(),
                            row[1].trim(),
                            row[2].trim().toUpperCase(),
                            new BigDecimal(row[3].trim()),
                            new BigDecimal(row[4].trim()),
                            LocalDate.parse(row[5].trim())));
                } catch (Exception e) {
                    throw new LedgerlineException("Malformed statement row " + rowNum + ": " + String.join(",", row), e);
                }
            }
        } catch (IOException | CsvValidationException e) {
            throw new LedgerlineException("Failed to read counterparty statement CSV", e);
        }
        return lines;
    }
}
