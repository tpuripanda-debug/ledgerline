// Tests for the TypeScript port, mirroring the Java suite's assertions
// (BusinessCalendarTest, TradeStateMachineTest, LedgerServiceTest,
// ReconciliationServiceTest, and the behaviour the integration tests check:
// idempotent replay, atomic outbox write, crash recovery, consumer dedup,
// full lifecycle with balanced postings, cancellation reversal).
import { test } from "node:test";
import assert from "node:assert/strict";
import { Ledgerline, isBusinessDay, nextBusinessDay, isLegal, parseStatement, type TradeMessage } from "../src/ledger";

const msg = (o: Partial<TradeMessage> = {}): TradeMessage => ({
  idempotencyKey: "key-001", tradeRef: "TRD-001", counterparty: "GSCO", instrument: "AAPL",
  side: "BUY", quantity: 1000, priceCents: 18725, tradeDate: "2026-09-02", ...o,
});

test("calendar: weekends and configured holidays are not business days; T+1 skips them", () => {
  assert.equal(isBusinessDay("2026-09-02"), true);
  assert.equal(isBusinessDay("2026-09-05"), false); // Saturday
  assert.equal(isBusinessDay("2026-09-07"), false); // Labor Day
  assert.equal(nextBusinessDay("2026-09-02"), "2026-09-03");
  assert.equal(nextBusinessDay("2026-09-04"), "2026-09-08"); // Fri -> skips weekend and Labor Day
  assert.equal(nextBusinessDay("2026-11-25"), "2026-11-27"); // skips Thanksgiving
});

test("state machine: happy path legal, no skipping, terminal states are final", () => {
  assert.ok(isLegal("NEW", "AFFIRMED") && isLegal("AFFIRMED", "SETTLING") && isLegal("SETTLING", "SETTLED"));
  assert.ok(!isLegal("NEW", "SETTLED") && !isLegal("NEW", "SETTLING"));
  for (const t of ["SETTLED", "FAILED", "CANCELLED"] as const) for (const to of ["NEW", "AFFIRMED", "SETTLING", "SETTLED", "FAILED", "CANCELLED"] as const) assert.ok(!isLegal(t, to));
  const l = new Ledgerline();
  const { trade } = l.submit(msg());
  assert.throws(() => l.settle(trade.id), /Illegal trade transition: NEW -> SETTLED/);
});

test("ledger: unbalanced and empty entries are rejected before any write", () => {
  const l = new Ledgerline();
  l.submit(msg());
  const before = JSON.stringify([...l.accounts.values()]);
  assert.throws(() => l.post("TRADE_CAPTURE", 1, "bad", [{ account: "FIRM-SECURITIES-USD", direction: "DEBIT", amount: 100 }, { account: "PAYABLE-GSCO-USD", direction: "CREDIT", amount: 99 }]), /not balanced/);
  assert.throws(() => l.post("TRADE_CAPTURE", 1, "empty", []), /no posting lines/);
  assert.equal(JSON.stringify([...l.accounts.values()]), before);
});

test("idempotency: replaying the same message books exactly once", () => {
  const l = new Ledgerline();
  const results = Array.from({ length: 20 }, () => l.submit(msg()));
  assert.equal(results.filter((r) => r.created).length, 1);
  assert.equal(new Set(results.map((r) => r.trade.id)).size, 1);
  assert.equal(l.trades.length, 1);
  assert.equal(l.entries.filter((e) => e.type === "TRADE_CAPTURE").length, 1);
  assert.equal(l.outbox.length, 1);
});

test("outbox: capture writes trade, postings and outbox row atomically, or none of them", () => {
  const l = new Ledgerline();
  l.faults.failCaptureAfterPosting = true;
  assert.throws(() => l.submit(msg()), /injected failure/);
  assert.equal(l.trades.length, 0);
  assert.equal(l.entries.length, 0);
  assert.equal(l.outbox.length, 0);
  assert.ok([...l.accounts.values()].every((a) => a.balance === 0));
  l.faults.failCaptureAfterPosting = false;
  l.submit(msg());
  assert.equal(l.trades.length, 1);
  assert.equal(l.outbox.length, 1);
});

test("outbox: a relay crash between send and mark re-sends, and the consumer applies each event once", () => {
  const l = new Ledgerline();
  const { trade } = l.submit(msg());
  l.affirm(trade.id);
  l.faults.crashRelayBeforeMark = true;
  l.relay();
  l.consume();
  l.faults.crashRelayBeforeMark = false;
  l.relay(); // the restarted relay finds the rows still unpublished and sends them again
  const { skipped } = l.consume();
  assert.equal(l.topic.length, 4, "each event delivered twice");
  assert.equal(skipped, 2, "duplicates skipped");
  assert.equal(l.applied.length, 2, "each event applied exactly once");
  assert.ok(l.outbox.every((e) => e.published));
});

test("lifecycle: capture, affirm, settle produces balanced postings and clears payable", () => {
  const l = new Ledgerline();
  const { trade } = l.submit(msg());
  l.affirm(trade.id);
  assert.equal(l.runSettlement("2026-09-02"), 0, "not due before T+1");
  assert.equal(l.runSettlement("2026-09-03"), 1);
  assert.equal(l.trades[0].status, "SETTLED");
  assert.ok(l.trialBalance().balanced);
  const notional = 1000 * 18725;
  assert.equal(l.accounts.get("PAYABLE-GSCO-USD")!.balance, 0);
  assert.equal(l.accounts.get("FIRM-SECURITIES-USD")!.balance, notional);
  assert.equal(l.accounts.get("FIRM-CASH-USD")!.balance, -notional);
});

test("cancellation reverses the capture postings", () => {
  const l = new Ledgerline();
  const { trade } = l.submit(msg({ side: "SELL" }));
  l.cancel(trade.id, "booked in error");
  assert.equal(l.entries.at(-1)!.type, "REVERSAL");
  assert.ok([...l.accounts.values()].every((a) => a.balance === 0));
  assert.ok(l.trialBalance().balanced);
});

test("reconciliation: every break type is classified", () => {
  const l = new Ledgerline();
  const trades: Partial<TradeMessage>[] = [
    { tradeRef: "T1", idempotencyKey: "k1" }, { tradeRef: "T2", idempotencyKey: "k2" }, { tradeRef: "T3", idempotencyKey: "k3" },
    { tradeRef: "T4", idempotencyKey: "k4" }, { tradeRef: "T5", idempotencyKey: "k5" }, { tradeRef: "T6", idempotencyKey: "k6" },
  ];
  for (const t of trades) l.affirm(l.submit(msg(t)).trade.id);
  const csv = `trade_ref,instrument,side,quantity,price,settlement_date
T1,AAPL,BUY,1000,187.25,2026-09-03
T2,AAPL,BUY,1000,189.00,2026-09-03
T3,AAPL,BUY,900,187.25,2026-09-03
T4,AAPL,BUY,1000,187.25,2026-09-04
T5,AAPL,SELL,1000,187.25,2026-09-03
T9,AAPL,BUY,1000,187.25,2026-09-03`;
  const breaks = l.reconcile("GSCO", parseStatement(csv));
  const by = Object.fromEntries(breaks.map((b) => [b.tradeRef, b.type]));
  assert.equal(by.T1, undefined, "clean match");
  assert.equal(by.T2, "PRICE");
  assert.equal(by.T3, "QUANTITY");
  assert.equal(by.T4, "TIMING");
  assert.equal(by.T5, "UNMATCHED");
  assert.equal(by.T6, "MISSING_LEG", "internal trade missing from statement");
  assert.equal(by.T9, "MISSING_LEG", "statement line missing internally");
});
