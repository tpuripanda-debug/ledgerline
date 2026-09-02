package com.ledgerline.api;

import com.ledgerline.trade.SettlementScheduler;
import com.ledgerline.trade.Trade;
import com.ledgerline.trade.TradeMessage;
import com.ledgerline.trade.TradeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Trades", description = "Trade capture and lifecycle")
public class TradeController {

    private final TradeService tradeService;
    private final SettlementScheduler settlementScheduler;

    public TradeController(TradeService tradeService, SettlementScheduler settlementScheduler) {
        this.tradeService = tradeService;
        this.settlementScheduler = settlementScheduler;
    }

    @Operation(summary = "Submit an inbound trade message. Idempotent on idempotencyKey: replaying the same key is a no-op.")
    @PostMapping("/trades")
    public ResponseEntity<TradeResponse> submit(@Valid @RequestBody TradeMessage message) {
        Trade trade = tradeService.submit(message);
        return ResponseEntity.status(HttpStatus.CREATED).body(TradeResponse.from(trade));
    }

    @GetMapping("/trades/{id}")
    public TradeResponse get(@PathVariable Long id) {
        return TradeResponse.from(tradeService.get(id));
    }

    @Operation(summary = "Affirm a NEW trade")
    @PostMapping("/trades/{id}/affirm")
    public TradeResponse affirm(@PathVariable Long id) {
        return TradeResponse.from(tradeService.affirm(id));
    }

    @Operation(summary = "Manually cancel a trade, reversing its capture postings")
    @PostMapping("/trades/{id}/cancel")
    public TradeResponse cancel(@PathVariable Long id, @Valid @RequestBody CancelRequest request) {
        return TradeResponse.from(tradeService.cancel(id, request.reason()));
    }

    @Operation(summary = "Manually mark a trade failed, reversing its capture postings")
    @PostMapping("/trades/{id}/fail")
    public TradeResponse fail(@PathVariable Long id, @Valid @RequestBody CancelRequest request) {
        return TradeResponse.from(tradeService.fail(id, request.reason()));
    }

    @Operation(summary = "Force the settlement sweep to run now, for demo/testing (normally a daily cron job)")
    @PostMapping("/settlement/run")
    public Map<String, Object> runSettlement(@RequestParam(required = false) LocalDate asOf) {
        int settled = settlementScheduler.runOnce(asOf == null ? LocalDate.now() : asOf);
        return Map.of("settledCount", settled);
    }
}
