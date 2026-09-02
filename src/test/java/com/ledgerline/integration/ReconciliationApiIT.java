package com.ledgerline.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerline.api.BreakResponse;
import com.ledgerline.trade.TradeMessage;
import com.ledgerline.trade.TradeService;
import com.ledgerline.trade.TradeSide;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

/**
 * Exercises the reconciliation REST flow end to end over real HTTP against
 * a real Postgres-backed service: capture two internal trades, upload a
 * counterparty CSV that intentionally disagrees with one of them on price
 * and omits the other, and confirm both breaks show up correctly
 * classified in the exception-queue endpoint.
 */
class ReconciliationApiIT extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;
    @Autowired
    private TradeService tradeService;

    @Test
    void ingestingAStatementProducesClassifiedBreaksInTheExceptionQueue() {
        String counterparty = "SOCGEN-" + System.nanoTime();
        LocalDate settleDate = LocalDate.now().plusDays(1);

        var priceBreakTrade = tradeService.submit(new TradeMessage(
                "idem-recon-1-" + System.nanoTime(), "TRD-RECON-1-" + System.nanoTime(), counterparty, "SPY",
                TradeSide.BUY, new BigDecimal("100"), new BigDecimal("500.00"), "USD", LocalDate.now()));
        tradeService.affirm(priceBreakTrade.getId());

        var missingLegTrade = tradeService.submit(new TradeMessage(
                "idem-recon-2-" + System.nanoTime(), "TRD-RECON-2-" + System.nanoTime(), counterparty, "QQQ",
                TradeSide.SELL, new BigDecimal("40"), new BigDecimal("380.00"), "USD", LocalDate.now()));
        tradeService.affirm(missingLegTrade.getId());

        String csv = "trade_ref,instrument,side,quantity,price,settlement_date\n"
                + priceBreakTrade.getTradeRef() + ",SPY,BUY,100,505.00," + priceBreakTrade.getSettlementDate() + "\n";
        // missingLegTrade deliberately omitted from the statement -> MISSING_LEG

        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(csv.getBytes(StandardCharsets.UTF_8)) {
            @Override
            public String getFilename() {
                return "statement.csv";
            }
        });

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        HttpEntity<MultiValueMap<String, Object>> request = new HttpEntity<>(body, headers);

        String url = "/api/v1/reconciliation/statements?counterparty=" + counterparty
                + "&statementDate=" + LocalDate.now();
        ResponseEntity<String> runResponse = restTemplate.postForEntity(url, request, String.class);
        assertThat(runResponse.getStatusCode().is2xxSuccessful()).isTrue();

        ResponseEntity<BreakResponse[]> breaksResponse = restTemplate.exchange(
                "/api/v1/reconciliation/breaks", HttpMethod.GET, null, BreakResponse[].class);
        assertThat(breaksResponse.getStatusCode().is2xxSuccessful()).isTrue();

        var breaks = java.util.Arrays.asList(breaksResponse.getBody());
        var priceBreak = breaks.stream().filter(b -> b.tradeRef().equals(priceBreakTrade.getTradeRef())).findFirst();
        var missingLegBreak = breaks.stream().filter(b -> b.tradeRef().equals(missingLegTrade.getTradeRef())).findFirst();

        assertThat(priceBreak).isPresent();
        assertThat(priceBreak.get().breakType()).isEqualTo("PRICE");

        assertThat(missingLegBreak).isPresent();
        assertThat(missingLegBreak.get().breakType()).isEqualTo("MISSING_LEG");

        // Resolve one and confirm the status flip is visible via the API.
        ResponseEntity<BreakResponse> resolved = restTemplate.postForEntity(
                "/api/v1/reconciliation/breaks/" + priceBreak.get().id() + "/resolve", null, BreakResponse.class);
        assertThat(resolved.getBody().status()).isEqualTo("RESOLVED");
    }
}
