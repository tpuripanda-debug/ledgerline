package com.ledgerline.api;

import com.ledgerline.common.LedgerlineException;
import com.ledgerline.common.NotFoundException;
import com.ledgerline.reconciliation.BreakStatus;
import com.ledgerline.reconciliation.BreakType;
import com.ledgerline.reconciliation.ReconciliationBreak;
import com.ledgerline.reconciliation.ReconciliationBreakRepository;
import com.ledgerline.reconciliation.ReconciliationRun;
import com.ledgerline.reconciliation.ReconciliationService;
import com.ledgerline.reconciliation.StatementCsvParser;
import com.ledgerline.reconciliation.StatementLine;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** The exception-queue API: ingest a counterparty statement, then browse/resolve the breaks it produced. */
@RestController
@RequestMapping("/api/v1/reconciliation")
@Tag(name = "Reconciliation", description = "Counterparty statement ingest and the break exception queue")
public class ReconciliationController {

    private final StatementCsvParser csvParser;
    private final ReconciliationService reconciliationService;
    private final ReconciliationBreakRepository breakRepository;

    public ReconciliationController(StatementCsvParser csvParser, ReconciliationService reconciliationService,
                                     ReconciliationBreakRepository breakRepository) {
        this.csvParser = csvParser;
        this.reconciliationService = reconciliationService;
        this.breakRepository = breakRepository;
    }

    @Operation(summary = "Ingest a counterparty statement CSV and run the diff/classification engine against internal books")
    @PostMapping(path = "/statements", consumes = "multipart/form-data")
    public ReconciliationRunResponse ingestStatement(@RequestParam String counterparty,
                                                       @RequestParam LocalDate statementDate,
                                                       @RequestPart("file") MultipartFile file) {
        try {
            List<StatementLine> lines = csvParser.parse(file.getInputStream());
            ReconciliationRun run = reconciliationService.reconcile(counterparty, statementDate, lines);
            return ReconciliationRunResponse.from(run);
        } catch (IOException e) {
            throw new LedgerlineException("Failed to read uploaded statement file", e);
        }
    }

    @Operation(summary = "The exception queue: open (or all) reconciliation breaks, optionally filtered by type")
    @GetMapping("/breaks")
    public List<BreakResponse> listBreaks(@RequestParam(required = false) BreakStatus status,
                                           @RequestParam(required = false) BreakType type) {
        List<ReconciliationBreak> breaks;
        if (status != null && type != null) {
            breaks = breakRepository.findAllByStatusAndBreakType(status, type);
        } else if (status != null) {
            breaks = breakRepository.findAllByStatus(status);
        } else if (type != null) {
            breaks = breakRepository.findAllByBreakType(type);
        } else {
            breaks = breakRepository.findAll();
        }
        return breaks.stream().map(BreakResponse::from).toList();
    }

    @Operation(summary = "Mark a break resolved")
    @PostMapping("/breaks/{id}/resolve")
    public BreakResponse resolve(@PathVariable Long id) {
        ReconciliationBreak b = breakRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Break not found: " + id));
        b.resolve();
        return BreakResponse.from(breakRepository.save(b));
    }
}
