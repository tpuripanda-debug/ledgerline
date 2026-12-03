import { Ledgerline, parseStatement, money, type Side, type Trade } from "./ledger";

const $ = <T extends HTMLElement = HTMLElement>(id: string) => document.getElementById(id) as T;
const esc = (s: string) => s.replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]!);

let L = new Ledgerline();
let lastMessage: Parameters<Ledgerline["submit"]>[0] | null = null;
const notes: { kind: string; text: string }[] = [];
const note = (kind: string, text: string) => { notes.unshift({ kind, text }); if (notes.length > 40) notes.pop(); };

const SAMPLE_STATEMENT = `trade_ref,instrument,side,quantity,price,settlement_date
TRD-001,AAPL,BUY,1000,187.25,2026-09-03
TRD-002,MSFT,SELL,500,412.55,2026-09-03
TRD-004,TSLA,BUY,250,241.10,2026-09-03
TRD-005,NVDA,BUY,400,120.80,2026-09-04
TRD-006,AMZN,SELL,150,178.40,2026-09-03`;

function seed() {
  L = new Ledgerline();
  const base = { counterparty: "GSCO", tradeDate: "2026-09-02" };
  const rows: [string, string, Side, number, number][] = [
    ["TRD-001", "AAPL", "BUY", 1000, 187.25], ["TRD-002", "MSFT", "SELL", 500, 412.1],
    ["TRD-003", "META", "BUY", 200, 505.6], ["TRD-004", "TSLA", "BUY", 300, 241.1], ["TRD-005", "NVDA", "BUY", 400, 120.8],
  ];
  rows.forEach(([ref, ins, side, q, p], i) => {
    const t = L.submit({ ...base, idempotencyKey: `key-00${i + 1}`, tradeRef: ref, instrument: ins, side, quantity: q, priceCents: Math.round(p * 100) }).trade;
    L.affirm(t.id);
  });
  L.relay(); L.consume();
  L.log.length = 0;
  notes.length = 0;
  note("info", "Seeded 5 affirmed trades with counterparty GSCO, trade date 2026-09-02. Try a replay, a settlement run, or a reconciliation.");
}

function act(fn: () => void) {
  try { fn(); } catch (e) { note("err", (e as Error).message); }
  for (const line of L.log.splice(0)) note("info", line);
  render();
}

function render() {
  // trades
  $("trades").innerHTML = L.trades.map((t) => `<tr>
    <td>${t.id}</td><td>${esc(t.tradeRef)}</td><td>${t.side} ${t.quantity} ${esc(t.instrument)}</td><td>${money(t.priceCents)}</td>
    <td>${money(t.quantity * t.priceCents)}</td><td>${t.settlementDate}</td><td><span class="st ${t.status}">${t.status}</span></td>
    <td class="acts">${actions(t)}</td></tr>`).join("") || `<tr><td colspan="8" class="muted">No trades</td></tr>`;
  document.querySelectorAll<HTMLButtonElement>("button[data-act]").forEach((b) => b.addEventListener("click", () => {
    const id = +b.dataset.id!;
    act(() => {
      if (b.dataset.act === "affirm") L.affirm(id);
      if (b.dataset.act === "cancel") L.cancel(id, "cancelled from console");
      if (b.dataset.act === "fail") L.fail(id, "failed from console");
      note("ok", `trade ${id}: ${b.dataset.act} ok`);
    });
  }));

  // accounts + trial balance
  $("accounts").innerHTML = [...L.accounts.values()].sort((a, b) => a.number.localeCompare(b.number)).map((a) =>
    `<tr><td>${esc(a.number)}</td><td class="muted">${a.type}</td><td>${money(a.balance)}</td><td class="muted">v${a.version}</td></tr>`).join("");
  const tb = L.trialBalance();
  $("tb").innerHTML = `Total debits ${money(tb.debits)} &nbsp; total credits ${money(tb.credits)} &nbsp; <span class="${tb.balanced ? "good" : "bad"}">${tb.balanced ? "balanced" : "NOT BALANCED"}</span> across ${L.entries.length} journal entries`;
  $("journal").innerHTML = L.entries.slice().reverse().slice(0, 12).map((e) => `<div class="je"><div><b>#${e.id} ${e.type}</b> <span class="muted">${esc(e.description)}</span></div>${e.postings.map((p) =>
    `<div class="pl"><span>${p.direction === "DEBIT" ? "DR" : "&nbsp;&nbsp;&nbsp;CR"} ${esc(p.account)}</span><span>${money(p.amount)}</span></div>`).join("")}</div>`).join("");

  // outbox / topic / consumer
  const unpub = L.outbox.filter((e) => !e.published).length;
  $("ob-stats").innerHTML = `
    <div class="kpi"><div class="k">Outbox rows</div><div class="v">${L.outbox.length}</div></div>
    <div class="kpi"><div class="k">Unpublished</div><div class="v ${unpub ? "warn" : ""}">${unpub}</div></div>
    <div class="kpi"><div class="k">Messages on topic</div><div class="v">${L.topic.length}</div></div>
    <div class="kpi"><div class="k">Applied by consumer</div><div class="v">${L.applied.length}</div></div>`;
  $("outbox").innerHTML = L.outbox.slice().reverse().slice(0, 10).map((e) => `<tr><td>${e.eventId}</td><td>${e.eventType}</td><td>${esc(e.tradeRef)}</td>
    <td class="${e.published ? "good" : "warn"}">${e.published ? "published" : "pending"}${e.attempts ? ` (${e.attempts} crashed send${e.attempts > 1 ? "s" : ""})` : ""}</td></tr>`).join("");
  const dupes = L.topic.length - new Set(L.topic.map((m) => m.eventId)).size;
  $("ob-note").innerHTML = `Duplicate deliveries on the topic: <b>${dupes}</b>. Events applied twice by the consumer: <b class="${L.applied.length === new Set(L.applied.map((a) => a.eventId)).size ? "good" : "bad"}">${L.applied.length - new Set(L.applied.map((a) => a.eventId)).size}</b>.`;

  // breaks
  $("breaks").innerHTML = L.breaks.map((b) => `<tr><td>${esc(b.tradeRef)}</td><td><span class="bt ${b.type}">${b.type}</span></td><td class="sev ${b.severity}">${b.severity}</td>
    <td class="small">${esc(b.detail)}</td></tr>`).join("") || `<tr><td colspan="4" class="muted">Run a reconciliation to fill the exception queue.</td></tr>`;

  $("log").innerHTML = notes.map((n) => `<div class="ev ${n.kind}">${esc(n.text)}</div>`).join("");
}

function actions(t: Trade) {
  const b = (act: string, label: string) => `<button class="mini" data-act="${act}" data-id="${t.id}">${label}</button>`;
  if (t.status === "NEW") return b("affirm", "Affirm") + b("cancel", "Cancel") + b("fail", "Fail");
  if (t.status === "AFFIRMED") return b("cancel", "Cancel") + b("fail", "Fail");
  return "";
}

// capture form
$("c-submit").addEventListener("click", () => {
  const m = {
    idempotencyKey: $<HTMLInputElement>("c-key").value.trim(), tradeRef: $<HTMLInputElement>("c-ref").value.trim(),
    counterparty: $<HTMLInputElement>("c-cp").value.trim(), instrument: $<HTMLInputElement>("c-ins").value.trim().toUpperCase(),
    side: $<HTMLSelectElement>("c-side").value as Side, quantity: parseInt($<HTMLInputElement>("c-qty").value, 10),
    priceCents: Math.round(parseFloat($<HTMLInputElement>("c-px").value) * 100), tradeDate: $<HTMLInputElement>("c-date").value,
  };
  lastMessage = m;
  act(() => { const r = L.submit(m); if (r.created) note("ok", `captured ${m.tradeRef}: capture postings and TRADE_CAPTURED outbox row written in one transaction`); });
  const n = parseInt(m.idempotencyKey.replace(/\D/g, "") || "0", 10) + 1;
  $<HTMLInputElement>("c-key").value = `key-${String(n).padStart(3, "0")}`;
  $<HTMLInputElement>("c-ref").value = `TRD-${String(n).padStart(3, "0")}`;
});
$("c-replay").addEventListener("click", () => {
  if (!lastMessage) { note("err", "Capture a trade first, then replay it."); render(); return; }
  const before = L.entries.length;
  act(() => { for (let i = 0; i < 5; i++) L.submit(lastMessage!); });
  note("ok", `5 replays of key ${lastMessage.idempotencyKey}: ${L.entries.length - before} new journal entries (expected 0)`);
  render();
});
$("f-capture").addEventListener("change", (e) => { L.faults.failCaptureAfterPosting = (e.target as HTMLInputElement).checked; });
$("f-relay").addEventListener("change", (e) => { L.faults.crashRelayBeforeMark = (e.target as HTMLInputElement).checked; });

// settlement + outbox + recon
$("s-run").addEventListener("click", () => act(() => L.runSettlement($<HTMLInputElement>("s-date").value)));
$("o-relay").addEventListener("click", () => act(() => {
  const n = L.relay();
  note(L.faults.crashRelayBeforeMark ? "err" : "ok", L.faults.crashRelayBeforeMark ? "relay sent pending rows to the topic, then crashed before marking them published" : `relay published ${n} row(s)`);
}));
$("o-consume").addEventListener("click", () => act(() => { const r = L.consume(); note("ok", `consumer: ${r.applied} applied, ${r.skipped} duplicate(s) skipped by event id`); }));
$("r-run").addEventListener("click", () => act(() => L.reconcile($<HTMLInputElement>("r-cp").value.trim(), parseStatement($<HTMLTextAreaElement>("r-csv").value))));
$("r-reset").addEventListener("click", () => { $<HTMLTextAreaElement>("r-csv").value = SAMPLE_STATEMENT; });
$("reset").addEventListener("click", () => { seed(); $<HTMLInputElement>("f-capture").checked = false; $<HTMLInputElement>("f-relay").checked = false; render(); });

$<HTMLTextAreaElement>("r-csv").value = SAMPLE_STATEMENT;
seed();
render();
