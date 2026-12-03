// TypeScript port of Ledgerline's domain logic for the browser demo:
//   trade/TradeService + TradeCaptureTransaction + TradeStateMachine
//   ledger/LedgerService + Account (normal-balance rules)
//   calendar/BusinessCalendar (weekends + the V2 migration's 2026 holidays)
//   outbox/OutboxService + OutboxRelay + EventDeduplicationService
//   reconciliation/ReconciliationService (break classification)
// PostgreSQL is replaced by in-memory tables with a transaction helper that
// restores a snapshot when anything inside throws (atomic commit or full
// rollback), and Kafka by an append-only topic array. Money is integer
// cents so the double-entry checks are exact.

export type Side = "BUY" | "SELL";
export type Status = "NEW" | "AFFIRMED" | "SETTLING" | "SETTLED" | "FAILED" | "CANCELLED";
export type AccountType = "CASH" | "SECURITIES" | "RECEIVABLE" | "PAYABLE";
export type Direction = "DEBIT" | "CREDIT";
export type BreakType = "TIMING" | "PRICE" | "QUANTITY" | "MISSING_LEG" | "UNMATCHED";
export type Severity = "LOW" | "MEDIUM" | "HIGH";

export interface TradeMessage {
  idempotencyKey: string; tradeRef: string; counterparty: string; instrument: string;
  side: Side; quantity: number; priceCents: number; tradeDate: string; // yyyy-mm-dd
}
export interface Trade extends Omit<TradeMessage, "tradeDate"> {
  id: number; tradeDate: string; settlementDate: string; status: Status; failureReason?: string;
  captureEntryId?: number; settlementEntryId?: number;
}
export interface Account { number: string; type: AccountType; owner: string; balance: number; version: number }
export interface Posting { account: string; direction: Direction; amount: number }
export interface JournalEntry { id: number; type: "TRADE_CAPTURE" | "SETTLEMENT" | "REVERSAL"; tradeId: number; description: string; postings: Posting[] }
export interface OutboxEvent { eventId: string; eventType: string; tradeRef: string; status: Status; published: boolean; attempts: number }
export interface StatementLine { tradeRef: string; instrument: string; side: string; quantity: number; priceCents: number; settlementDate: string }
export interface Break { tradeRef: string; type: BreakType; severity: Severity; internal: string; external: string; detail: string }

const ALLOWED: Record<Status, Status[]> = {
  NEW: ["AFFIRMED", "CANCELLED", "FAILED"],
  AFFIRMED: ["SETTLING", "CANCELLED", "FAILED"],
  SETTLING: ["SETTLED", "FAILED"],
  SETTLED: [], FAILED: [], CANCELLED: [],
};
export const isLegal = (from: Status, to: Status) => ALLOWED[from].includes(to);

// BusinessCalendar: weekends plus the holiday table seeded by V2__trades_and_calendar.sql.
export const HOLIDAYS_2026 = ["2026-01-01", "2026-01-19", "2026-02-16", "2026-04-03", "2026-05-25", "2026-06-19", "2026-07-03", "2026-09-07", "2026-11-26", "2026-12-25"];
export function isBusinessDay(d: string) {
  const dow = new Date(d + "T00:00:00Z").getUTCDay();
  return dow !== 0 && dow !== 6 && !HOLIDAYS_2026.includes(d);
}
export function nextBusinessDay(d: string) {
  const t = new Date(d + "T00:00:00Z");
  do { t.setUTCDate(t.getUTCDate() + 1); } while (!isBusinessDay(t.toISOString().slice(0, 10)));
  return t.toISOString().slice(0, 10);
}

export const money = (cents: number) => (cents < 0 ? "-" : "") + "$" + (Math.abs(cents) / 100).toLocaleString("en-US", { minimumFractionDigits: 2, maximumFractionDigits: 2 });

export class Ledgerline {
  trades: Trade[] = [];
  accounts = new Map<string, Account>();
  entries: JournalEntry[] = [];
  outbox: OutboxEvent[] = [];
  topic: { eventId: string; eventType: string; tradeRef: string }[] = []; // stands in for the Kafka topic
  processed = new Set<string>(); // consumer-side processed_events table
  applied: { eventId: string; eventType: string; tradeRef: string }[] = [];
  breaks: Break[] = [];
  log: string[] = [];
  private seq = { trade: 1, entry: 1, event: 1 };

  /** Fault injection for the demo, mirroring the crash windows TransactionalOutboxIT forces. */
  faults = { failCaptureAfterPosting: false, crashRelayBeforeMark: false };

  // ---- transaction helper: commit everything or nothing ----------------------
  private tx<T>(fn: () => T): T {
    const snap = {
      trades: structuredClone(this.trades), accounts: structuredClone(this.accounts), entries: structuredClone(this.entries),
      outbox: structuredClone(this.outbox), seq: { ...this.seq },
    };
    try {
      return fn();
    } catch (e) {
      this.trades = snap.trades; this.accounts = snap.accounts; this.entries = snap.entries; this.outbox = snap.outbox; this.seq = snap.seq;
      throw e;
    }
  }

  // ---- accounts (AccountService) -----------------------------------------------
  private getOrCreate(number: string, type: AccountType, owner: string) {
    let a = this.accounts.get(number);
    if (!a) { a = { number, type, owner, balance: 0, version: 0 }; this.accounts.set(number, a); }
    return a;
  }
  private firmCash() { return this.getOrCreate("FIRM-CASH-USD", "CASH", "FIRM"); }
  private firmSecurities() { return this.getOrCreate("FIRM-SECURITIES-USD", "SECURITIES", "FIRM"); }
  private receivable(cp: string) { return this.getOrCreate(`RECEIVABLE-${cp}-USD`, "RECEIVABLE", cp); }
  private payable(cp: string) { return this.getOrCreate(`PAYABLE-${cp}-USD`, "PAYABLE", cp); }

  // ---- LedgerService ---------------------------------------------------------------
  post(type: JournalEntry["type"], tradeId: number, description: string, lines: Posting[]): JournalEntry {
    const debits = lines.filter((l) => l.direction === "DEBIT").reduce((s, l) => s + l.amount, 0);
    const credits = lines.filter((l) => l.direction === "CREDIT").reduce((s, l) => s + l.amount, 0);
    if (lines.length === 0) throw new Error("Journal entry has no posting lines");
    if (debits !== credits) throw new Error(`Journal entry not balanced: debits=${debits} credits=${credits}`);
    const entry: JournalEntry = { id: this.seq.entry++, type, tradeId, description, postings: [] };
    for (const l of lines) {
      const a = this.accounts.get(l.account)!;
      const increasesOnDebit = a.type === "CASH" || a.type === "SECURITIES" || a.type === "RECEIVABLE";
      a.balance += (l.direction === "DEBIT") === increasesOnDebit ? l.amount : -l.amount;
      a.version++;
      entry.postings.push({ ...l });
    }
    this.entries.push(entry);
    return entry;
  }
  reverse(original: JournalEntry, description: string) {
    return this.post("REVERSAL", original.tradeId, description,
      original.postings.map((p) => ({ account: p.account, direction: p.direction === "DEBIT" ? "CREDIT" : "DEBIT", amount: p.amount })));
  }

  // ---- OutboxService ----------------------------------------------------------------
  private publishEvent(t: Trade, eventType: string) {
    const eventId = "evt-" + String(this.seq.event++).padStart(4, "0");
    this.outbox.push({ eventId, eventType, tradeRef: t.tradeRef, status: t.status, published: false, attempts: 0 });
  }

  // ---- TradeService -----------------------------------------------------------------
  /** Returns the trade and whether this call created it (false = idempotent replay). */
  submit(m: TradeMessage): { trade: Trade; created: boolean } {
    const existing = this.trades.find((t) => t.idempotencyKey === m.idempotencyKey);
    if (existing) { this.log.push(`replay of key ${m.idempotencyKey}: returned trade ${existing.id}, nothing booked`); return { trade: existing, created: false }; }
    const trade = this.tx(() => {
      if (this.trades.some((t) => t.tradeRef === m.tradeRef)) throw new Error(`unique constraint: trade_ref ${m.tradeRef} already exists`);
      const t: Trade = { ...m, id: this.seq.trade++, settlementDate: nextBusinessDay(m.tradeDate), status: "NEW" };
      this.trades.push(t);
      const notional = m.quantity * m.priceCents;
      const sec = this.firmSecurities().number, rec = this.receivable(m.counterparty).number, pay = this.payable(m.counterparty).number;
      const lines: Posting[] = m.side === "BUY"
        ? [{ account: sec, direction: "DEBIT", amount: notional }, { account: pay, direction: "CREDIT", amount: notional }]
        : [{ account: rec, direction: "DEBIT", amount: notional }, { account: sec, direction: "CREDIT", amount: notional }];
      t.captureEntryId = this.post("TRADE_CAPTURE", t.id, `Trade capture ${t.tradeRef}`, lines).id;
      if (this.faults.failCaptureAfterPosting) throw new Error("injected failure after postings, before outbox write");
      this.publishEvent(t, "TRADE_CAPTURED");
      return t;
    });
    this.log.push(`captured ${trade.tradeRef} (trade ${trade.id}), settles ${trade.settlementDate}`);
    return { trade, created: true };
  }

  private transition(id: number, to: Status, eventType: string, extra?: (t: Trade) => void) {
    return this.tx(() => {
      const t = this.trades.find((x) => x.id === id);
      if (!t) throw new Error(`Trade not found: ${id}`);
      if (!isLegal(t.status, to)) throw new Error(`Illegal trade transition: ${t.status} -> ${to}`);
      extra?.(t);
      t.status = to;
      this.publishEvent(t, eventType);
      return t;
    });
  }
  affirm(id: number) { return this.transition(id, "AFFIRMED", "TRADE_AFFIRMED"); }
  startSettlement(id: number) { return this.transition(id, "SETTLING", "TRADE_SETTLING"); }
  settle(id: number) {
    return this.transition(id, "SETTLED", "TRADE_SETTLED", (t) => {
      const notional = t.quantity * t.priceCents;
      const cash = this.firmCash().number, rec = this.receivable(t.counterparty).number, pay = this.payable(t.counterparty).number;
      const lines: Posting[] = t.side === "BUY"
        ? [{ account: pay, direction: "DEBIT", amount: notional }, { account: cash, direction: "CREDIT", amount: notional }]
        : [{ account: cash, direction: "DEBIT", amount: notional }, { account: rec, direction: "CREDIT", amount: notional }];
      t.settlementEntryId = this.post("SETTLEMENT", t.id, `Settlement ${t.tradeRef}`, lines).id;
    });
  }
  private reverseCapture(t: Trade, why: string) {
    const cap = this.entries.find((e) => e.id === t.captureEntryId);
    if (cap) this.reverse(cap, why);
  }
  cancel(id: number, reason: string) { return this.transition(id, "CANCELLED", "TRADE_CANCELLED", (t) => this.reverseCapture(t, `Cancellation of ${t.tradeRef}: ${reason}`)); }
  fail(id: number, reason: string) { return this.transition(id, "FAILED", "TRADE_FAILED", (t) => { this.reverseCapture(t, `Failure of ${t.tradeRef}: ${reason}`); t.failureReason = reason; }); }

  /** SettlementScheduler.runOnce: settle every AFFIRMED trade due on or before asOf. */
  runSettlement(asOf: string) {
    let settled = 0;
    for (const t of this.trades.filter((x) => x.status === "AFFIRMED" && x.settlementDate <= asOf)) {
      try { this.startSettlement(t.id); this.settle(t.id); settled++; }
      catch (e) { this.fail(t.id, "Settlement sweep error: " + (e as Error).message); }
    }
    this.log.push(`settlement run as of ${asOf}: ${settled} settled`);
    return settled;
  }

  // ---- OutboxRelay + consumer ----------------------------------------------------------
  relay() {
    let published = 0;
    for (const ev of this.outbox.filter((e) => !e.published)) {
      this.topic.push({ eventId: ev.eventId, eventType: ev.eventType, tradeRef: ev.tradeRef });
      if (this.faults.crashRelayBeforeMark) { ev.attempts++; continue; } // sent, but the relay died before marking it
      ev.published = true;
      published++;
    }
    return published;
  }
  /** TradeEventConsumer + EventDeduplicationService: apply each event id at most once. */
  consume() {
    let applied = 0, skipped = 0;
    for (let i = this.consumedOffset; i < this.topic.length; i++) {
      const m = this.topic[i];
      if (this.processed.has(m.eventId)) { skipped++; continue; }
      this.processed.add(m.eventId);
      this.applied.push(m);
      applied++;
    }
    this.consumedOffset = this.topic.length;
    return { applied, skipped };
  }
  private consumedOffset = 0;

  // ---- ReconciliationService -------------------------------------------------------------
  reconcile(counterparty: string, lines: StatementLine[]) {
    const internal = new Map(this.trades.filter((t) => t.counterparty === counterparty && ["AFFIRMED", "SETTLING", "SETTLED"].includes(t.status)).map((t) => [t.tradeRef, t]));
    const external = new Map(lines.map((l) => [l.tradeRef, l]));
    const refs = [...new Set([...internal.keys(), ...external.keys()])];
    const d = (x: Trade | StatementLine) => `${x.side} ${x.quantity} ${x.instrument}@${(x.priceCents / 100).toFixed(2)} settle=${x.settlementDate}`;
    const out: Break[] = [];
    for (const ref of refs) {
      const i = internal.get(ref), e = external.get(ref);
      if (!i) { out.push({ tradeRef: ref, type: "MISSING_LEG", severity: "HIGH", internal: "none", external: d(e!), detail: `Counterparty statement has trade ${ref} with no matching internal trade` }); continue; }
      if (!e) { out.push({ tradeRef: ref, type: "MISSING_LEG", severity: "HIGH", internal: d(i), external: "none", detail: `Internal book has trade ${ref} with no matching counterparty statement line` }); continue; }
      if (i.instrument.toUpperCase() !== e.instrument.toUpperCase() || i.side !== e.side.toUpperCase()) {
        out.push({ tradeRef: ref, type: "UNMATCHED", severity: "MEDIUM", internal: d(i), external: d(e), detail: `Trade ${ref} matched by ref but instrument/side disagree` }); continue;
      }
      if (i.quantity !== e.quantity) {
        const diff = Math.abs(i.quantity - e.quantity);
        out.push({ tradeRef: ref, type: "QUANTITY", severity: diff > i.quantity * 0.1 ? "HIGH" : "MEDIUM", internal: d(i), external: d(e), detail: `quantity mismatch: internal=${i.quantity} external=${e.quantity}` }); continue;
      }
      if (Math.abs(i.priceCents - e.priceCents) > 1) {
        const rel = Math.abs(i.priceCents - e.priceCents) / i.priceCents;
        out.push({ tradeRef: ref, type: "PRICE", severity: rel > 0.01 ? "HIGH" : "LOW", internal: d(i), external: d(e), detail: `price mismatch: internal=${(i.priceCents / 100).toFixed(2)} external=${(e.priceCents / 100).toFixed(2)}` }); continue;
      }
      if (i.settlementDate !== e.settlementDate) {
        out.push({ tradeRef: ref, type: "TIMING", severity: "LOW", internal: d(i), external: d(e), detail: `settlement date mismatch: internal=${i.settlementDate} external=${e.settlementDate}` });
      }
    }
    this.breaks = out;
    this.log.push(`reconciled ${lines.length} statement lines for ${counterparty}: ${out.length} breaks`);
    return out;
  }

  // ---- checks shown on the page ----------------------------------------------------------
  trialBalance() {
    let debits = 0, credits = 0;
    for (const e of this.entries) for (const p of e.postings) (p.direction === "DEBIT" ? (debits += p.amount) : (credits += p.amount));
    return { debits, credits, balanced: debits === credits };
  }
}

/** StatementCsvParser: header row, then trade_ref,instrument,side,quantity,price,settlement_date. */
export function parseStatement(csv: string): StatementLine[] {
  const rows = csv.trim().split(/\r?\n/).slice(1);
  return rows.filter((r) => r.trim()).map((r, i) => {
    const c = r.split(",").map((x) => x.trim());
    if (c.length < 6 || !/^\d{4}-\d{2}-\d{2}$/.test(c[5]) || isNaN(+c[3]) || isNaN(+c[4])) throw new Error(`Malformed statement row ${i + 2}: ${r}`);
    return { tradeRef: c[0], instrument: c[1], side: c[2].toUpperCase(), quantity: +c[3], priceCents: Math.round(+c[4] * 100), settlementDate: c[5] };
  });
}
