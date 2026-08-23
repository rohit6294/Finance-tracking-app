/**
 * Pattern extractor for the parser test harness.
 *
 * There is no JVM on this machine, so the Kotlin parser cannot be compiled or unit
 * tested here. What can be tested is the part where the bugs actually live: the
 * regular expressions and the order they are applied in.
 *
 * Rather than hand-copying the patterns into JavaScript — where they would silently
 * drift from the Kotlin within a day — this reads the `.kt` sources and pulls the
 * regex literals straight out of them. The patterns exercised by the corpus are
 * therefore the ones that ship.
 *
 * Every extracted group is checked against an expected count at load time. If a
 * refactor changes the source shape enough that extraction stops finding patterns,
 * the harness fails loudly instead of quietly passing with an empty rule set — a
 * test suite that finds nothing must never look like a test suite that found no bugs.
 */

import { readFileSync } from 'node:fs';
import { join } from 'node:path';

const PARSER_DIR = join(
  process.cwd(),
  'app/src/main/java/com/guptafinance/app/capture/parser',
);

function source(file) {
  return readFileSync(join(PARSER_DIR, `${file}.kt`), 'utf8');
}

/** Kotlin `private const val NAME = """..."""` -> { NAME: '...' } */
function extractConsts(text) {
  const consts = {};
  const re = /private const val (\w+)\s*=\s*"""([\s\S]*?)"""/g;
  for (const m of text.matchAll(re)) consts[m[1]] = m[2];
  return consts;
}

/** Resolve Kotlin `$NAME` interpolation inside a raw string. */
function interpolate(src, consts) {
  return src.replace(/\$(\w+)/g, (whole, name) =>
    Object.prototype.hasOwnProperty.call(consts, name) ? consts[name] : whole,
  );
}

/**
 * One or more `"""..."""` raw strings joined by Kotlin's `+`, as a single source.
 *
 * The long patterns in AmountExtractor are split across lines with `+` to stay
 * readable, so an extractor that only understands a single raw string per `Regex(...)`
 * silently truncates them mid-pattern and produces an unbalanced expression.
 */
const RAW_CHAIN = String.raw`"""[\s\S]*?"""(?:\s*\+\s*"""[\s\S]*?""")*`;

function joinRawChain(chain) {
  return [...chain.matchAll(/"""([\s\S]*?)"""/g)].map((m) => m[1]).join('');
}

/**
 * Kotlin regex literals, in source order, from a slice of text.
 *
 * Handles the forms used in this codebase: `Regex("""...""")`, the same with
 * `, RegexOption.IGNORE_CASE)`, and multi-part concatenated raw strings. Kotlin raw
 * strings need no unescaping — the backslashes in the file are already the ones the
 * regex engine wants.
 */
function extractRegexes(slice, consts) {
  const out = [];
  const re = new RegExp(
    String.raw`Regex\(\s*(` + RAW_CHAIN + String.raw`)\s*(,\s*RegexOption\.IGNORE_CASE)?\s*,?\s*\)`,
    'g',
  );
  for (const m of slice.matchAll(re)) {
    const src = interpolate(joinRawChain(m[1]), consts);
    const flags = m[2] ? 'i' : '';
    out.push({ source: src, flags, re: new RegExp(src, flags) });
  }
  return out;
}

/**
 * The body of a `val NAME = ...` declaration, up to the next top-level `val`/`fun`.
 * Crude but adequate, and guarded by the count assertions below.
 */
function declarationBody(text, name) {
  const start = text.search(new RegExp(`(?:private\\s+)?val ${name}\\b`));
  if (start < 0) throw new Error(`declaration not found: ${name}`);
  const rest = text.slice(start + 1);
  const end = rest.search(/\n {4}(?:private |internal )?(?:val|fun|const|data class|companion) /);
  return end < 0 ? rest : rest.slice(0, end);
}

function group(text, name, consts, expectedAtLeast) {
  const patterns = extractRegexes(declarationBody(text, name), consts);
  if (patterns.length < expectedAtLeast) {
    throw new Error(
      `extraction failed for ${name}: found ${patterns.length} patterns, ` +
        `expected at least ${expectedAtLeast}. The harness is not testing what it claims to.`,
    );
  }
  return patterns;
}

/** Labelled pairs: `"label" to Regex("""...""")`. */
function labelledGroup(text, name, consts, expectedAtLeast) {
  const body = declarationBody(text, name);
  const out = [];
  const re = /"([\w-]+)"\s*to\s*\n?\s*Regex\(\s*"""([\s\S]*?)"""\s*(,\s*RegexOption\.IGNORE_CASE)?\s*,?\s*\)/g;
  for (const m of body.matchAll(re)) {
    out.push({
      label: m[1],
      re: new RegExp(interpolate(m[2], consts), m[3] ? 'i' : ''),
    });
  }
  if (out.length < expectedAtLeast) {
    throw new Error(
      `extraction failed for ${name}: found ${out.length} labelled patterns, expected ${expectedAtLeast}+`,
    );
  }
  return out;
}

/** Reverse pairs: `Regex("""...""") to "label"`. */
function reverseLabelledGroup(text, name, consts, expectedAtLeast) {
  const body = declarationBody(text, name);
  const out = [];
  const re = /Regex\(\s*"""([\s\S]*?)"""\s*(,\s*RegexOption\.IGNORE_CASE)?\s*,?\s*\)\s*to\s*"([^"]+)"/g;
  for (const m of body.matchAll(re)) {
    out.push({
      label: m[3],
      re: new RegExp(interpolate(m[1], consts), m[2] ? 'i' : ''),
    });
  }
  if (out.length < expectedAtLeast) {
    throw new Error(
      `extraction failed for ${name}: found ${out.length} labelled patterns, expected ${expectedAtLeast}+`,
    );
  }
  return out;
}

/** Kotlin `listOf("a", "b").map { ... }` -> ['a', 'b'] */
function extractStringList(text, name, expectedAtLeast) {
  const body = declarationBody(text, name);
  const out = [...body.matchAll(/"([^"\\\n]+)"/g)].map((m) => m[1]);
  if (out.length < expectedAtLeast) {
    throw new Error(
      `extraction failed for ${name}: found ${out.length} strings, expected ${expectedAtLeast}+`,
    );
  }
  return out;
}

// --------------------------------------------------------------- AmountExtractor

const amountSrc = source('AmountExtractor');
const amountConsts = extractConsts(amountSrc);

if (!amountConsts.NUMBER || !amountConsts.CURRENCY) {
  throw new Error('AmountExtractor NUMBER/CURRENCY consts not found');
}

const SANITY_MAX_PAISE = 100_00_00_000_00;

export const amount = {
  balanceClauses: group(amountSrc, 'balanceClauses', amountConsts, 3),
  currencyPrefixed: group(amountSrc, 'currencyPrefixed', amountConsts, 1)[0],
  verbAnchors: extractStringList(amountSrc, 'verbAnchored', 30),
  consts: amountConsts,
};

/** Mirrors the Kotlin `.map { Regex("""\b${escape(anchor)}\b\s*\.?\s*$CURRENCY?\s*($NUMBER)""") }`. */
function escapeLiteral(s) {
  return s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}
amount.verbAnchored = amount.verbAnchors.map((anchor) => ({
  anchor,
  re: new RegExp(
    `\\b${escapeLiteral(anchor)}\\b\\s*\\.?\\s*(?:${amountConsts.CURRENCY})?\\s*(${amountConsts.NUMBER})`,
    'i',
  ),
}));

export function maskBalances(body) {
  let masked = body;
  for (const { source: src, flags } of amount.balanceClauses) {
    masked = masked.replace(new RegExp(src, flags + 'g'), (m) => ' '.repeat(m.length));
  }
  return masked;
}

function toPaise(raw) {
  const cleaned = raw.trim().replace(/[,.]+$/, '').replace(/,/g, '');
  const rupees = Number.parseFloat(cleaned);
  if (!Number.isFinite(rupees)) return null;
  const paise = Math.round(rupees * 100);
  return paise >= 1 && paise <= SANITY_MAX_PAISE ? paise : null;
}

export function containsAmount(body) {
  const masked = maskBalances(body.slice(0, 4000));
  if (amount.currencyPrefixed.re.test(masked)) return true;
  return amount.verbAnchored.some(({ re }) => re.test(masked));
}

export function extractAmount(body) {
  const masked = maskBalances(body.slice(0, 4000));
  for (const { re } of amount.verbAnchored) {
    const m = re.exec(masked);
    if (!m) continue;
    const paise = toPaise(m[1]);
    if (paise !== null) return paise;
  }
  const global = new RegExp(amount.currencyPrefixed.source, amount.currencyPrefixed.flags + 'g');
  for (const m of masked.matchAll(global)) {
    const paise = toPaise(m[1]);
    if (paise !== null) return paise;
  }
  return null;
}

// -------------------------------------------------------------- MessageClassifier

const classSrc = source('MessageClassifier');
const classConsts = extractConsts(classSrc);

export const classifier = {
  otp: group(classSrc, 'otpPatterns', classConsts, 3),
  request: group(classSrc, 'requestPatterns', classConsts, 5),
  failure: group(classSrc, 'failurePatterns', classConsts, 10),
  digest: group(classSrc, 'digestPatterns', classConsts, 4),
  statement: group(classSrc, 'statementPatterns', classConsts, 9),
  hardPromo: group(classSrc, 'hardPromoPatterns', classConsts, 12),
  softPromo: group(classSrc, 'softPromoPatterns', classConsts, 7),
  upcoming: group(classSrc, 'upcomingPatterns', classConsts, 9),
  reversal: group(classSrc, 'reversalPatterns', classConsts, 2),
  refund: group(classSrc, 'refundPatterns', classConsts, 1),
  cardBill: group(classSrc, 'cardBillPatterns', classConsts, 4),
  selfTransfer: group(classSrc, 'selfTransferPatterns', classConsts, 5),
  debit: group(classSrc, 'debitPatterns', classConsts, 16),
  credit: group(classSrc, 'creditPatterns', classConsts, 9),
  balanceEnquiry: group(classSrc, 'balanceEnquiry', classConsts, 1)[0],
};

const anyMatch = (patterns, body) => patterns.some(({ re }) => re.test(body));
const earliest = (patterns, body) => {
  let best = null;
  for (const { re } of patterns) {
    const m = re.exec(body);
    if (m && (best === null || m.index < best)) best = m.index;
  }
  return best;
};

export function classify(body) {
  if (!body || !body.trim()) return { kind: 'NOT_FINANCIAL', reason: 'empty' };

  if (anyMatch(classifier.otp, body)) return { kind: 'NOT_FINANCIAL', reason: 'OTP' };
  if (anyMatch(classifier.request, body)) return { kind: 'NOT_FINANCIAL', reason: 'collect request' };
  if (anyMatch(classifier.failure, body)) return { kind: 'NOT_FINANCIAL', reason: 'failed transaction' };
  if (anyMatch(classifier.digest, body)) return { kind: 'NOT_FINANCIAL', reason: 'spend digest' };
  if (anyMatch(classifier.statement, body)) return { kind: 'NOT_FINANCIAL', reason: 'statement' };
  if (anyMatch(classifier.hardPromo, body)) return { kind: 'NOT_FINANCIAL', reason: 'promotion' };

  const hasMovementVerb =
    anyMatch(classifier.debit, body) || anyMatch(classifier.credit, body);

  if (!hasMovementVerb && anyMatch(classifier.softPromo, body)) {
    return { kind: 'NOT_FINANCIAL', reason: 'promotion' };
  }

  if (anyMatch(classifier.upcoming, body)) return { kind: 'NOT_FINANCIAL', reason: 'not yet due' };

  if (!containsAmount(body)) {
    return {
      kind: 'NOT_FINANCIAL',
      reason: classifier.balanceEnquiry.re.test(body) ? 'balance enquiry' : 'no rupee amount',
    };
  }

  if (anyMatch(classifier.refund, body)) return { kind: 'MOVEMENT', movement: 'CREDIT' };
  if (anyMatch(classifier.reversal, body)) return { kind: 'MOVEMENT', movement: 'REVERSAL' };
  if (anyMatch(classifier.cardBill, body)) return { kind: 'MOVEMENT', movement: 'CARD_BILL_PAYMENT' };
  if (anyMatch(classifier.selfTransfer, body)) return { kind: 'MOVEMENT', movement: 'SELF_TRANSFER' };

  const debitAt = earliest(classifier.debit, body);
  const creditAt = earliest(classifier.credit, body);

  if (debitAt === null && creditAt === null) return { kind: 'UNCLEAR' };
  if (creditAt === null) return { kind: 'MOVEMENT', movement: 'DEBIT' };
  if (debitAt === null) return { kind: 'MOVEMENT', movement: 'CREDIT' };
  return { kind: 'MOVEMENT', movement: debitAt <= creditAt ? 'DEBIT' : 'CREDIT' };
}

// ---------------------------------------------------------------- FieldExtractors

const fieldSrc = source('FieldExtractors');
const fieldConsts = extractConsts(fieldSrc);

export const fields = {
  maskedDigits: group(fieldSrc, 'maskedDigits', fieldConsts, 3),
  referencePatterns: group(fieldSrc, 'referencePatterns', fieldConsts, 5),
  vpaPattern: group(fieldSrc, 'vpaPattern', fieldConsts, 1)[0],
  vpaWithLegalName: group(fieldSrc, 'vpaWithLegalName', fieldConsts, 1)[0],
  boilerplateStart: group(fieldSrc, 'boilerplateStart', fieldConsts, 12),
  counterpartyPatterns: labelledGroup(fieldSrc, 'counterpartyPatterns', fieldConsts, 11),
  clauseBreak: group(fieldSrc, 'clauseBreak', fieldConsts, 1)[0],
  channelHints: reverseLabelledGroup(fieldSrc, 'channelHints', fieldConsts, 11),
  nameTerminators: extractStringList(fieldSrc, 'nameTerminators', 25),
  notNames: extractStringList(fieldSrc, 'notNames', 30),
  notNamePatterns: group(fieldSrc, 'notNamePatterns', fieldConsts, 3),
};

export function accountLast4(body) {
  for (const { re } of fields.maskedDigits) {
    const m = re.exec(body);
    if (m) return m[1].slice(-4);
  }
  return null;
}

export function referenceNumber(body) {
  for (const { re } of fields.referencePatterns) {
    const m = re.exec(body);
    if (!m) continue;
    const digits = (m[1].match(/\d/g) || []).length;
    if (digits >= 4) return m[1];
  }
  return null;
}

export function vpa(body) {
  const m = fields.vpaPattern.re.exec(body);
  return m ? m[1] : null;
}

export function stripBoilerplate(body) {
  let cut = null;
  for (const { re } of fields.boilerplateStart) {
    const m = re.exec(body);
    if (m && m.index > 0 && (cut === null || m.index < cut)) cut = m.index;
  }
  return cut === null ? body : body.slice(0, cut);
}

function normalize(input) {
  return input
    .toUpperCase()
    .replace(/[^A-Z0-9 ]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

function nameFromVpa(handle) {
  const local = handle.split('@')[0];
  if (!local) return null;
  if (/^\d+$/.test(local)) return null;
  const candidate = normalize(local.replace(/[._-]/g, ' '));
  return candidate || null;
}

function cleanCounterparty(raw) {
  let text = raw.trim().replace(/^[/\-*.:]+|[/\-*.:]+$/g, '');
  for (const prefix of ['UPI/', 'UPI-', 'IMPS/', 'NEFT/', 'RTGS/', 'POS ', 'ATM ', 'ACH/']) {
    if (text.toUpperCase().startsWith(prefix)) text = text.slice(prefix.length);
  }
  if (text.includes('/')) {
    const segments = text.split('/').map((s) => s.trim()).filter(Boolean);
    const nameLike = segments.find(
      (s) =>
        s.length >= 3 &&
        (s.match(/[A-Za-z]/g) || []).length >= s.length / 2 &&
        s.toUpperCase() !== 'UPI',
    );
    if (nameLike) text = nameLike;
  }
  return text.trim().slice(0, 60);
}

function truncateAtTerminator(raw) {
  const breakAt = fields.clauseBreak.re.exec(raw);
  const untilBreak = breakAt ? raw.slice(0, breakAt.index) : raw;
  const padded = ` ${untilBreak}`.toLowerCase();
  let cutAt = untilBreak.length;
  for (const terminator of fields.nameTerminators) {
    const index = padded.indexOf(terminator);
    if (index > 0) cutAt = Math.min(cutAt, index);
  }
  return untilBreak.slice(0, cutAt).trim();
}

function isUsableName(candidate) {
  const n = normalize(candidate);
  if (n.length < 3) return false;
  if (fields.notNames.includes(n)) return false;
  if (fields.notNamePatterns.some(({ re }) => re.test(n))) return false;
  return /[A-Z]{2}/.test(n);
}

export function counterparty(body) {
  const text = stripBoilerplate(body);

  const legal = fields.vpaWithLegalName.re.exec(text);
  if (legal) {
    const cleaned = cleanCounterparty(legal[1]);
    if (isUsableName(cleaned)) return { name: cleaned, via: 'vpa-legal-name', channelOnly: false };
  }

  const handle = vpa(text);
  if (handle) {
    const derived = nameFromVpa(handle);
    if (derived && isUsableName(derived)) return { name: derived, via: 'vpa', channelOnly: false };
  }

  for (const { label, re } of fields.counterpartyPatterns) {
    const m = re.exec(text);
    if (!m || !m[1]) continue;
    const cleaned = cleanCounterparty(truncateAtTerminator(m[1]));
    if (isUsableName(cleaned)) return { name: cleaned, via: label, channelOnly: false };
  }

  for (const { label, re } of fields.channelHints) {
    if (re.test(text)) return { name: label, via: 'channel', channelOnly: true };
  }
  return null;
}

// -------------------------------------------------------------- SenderClassifier

const senderSrc = source('SenderClassifier');
const senderConsts = extractConsts(senderSrc);

const dltFormat = group(senderSrc, 'dltFormat', senderConsts, 1)[0].re;
const bareHeader = group(senderSrc, 'bareHeader', senderConsts, 1)[0].re;

function extractHeaderMap(text) {
  const body = declarationBody(text, 'bankHeaders');
  const map = new Map();
  const re = /"(\w+)"\s*to\s*listOf\(([^)]*)\)/g;
  for (const m of body.matchAll(re)) {
    for (const h of m[2].matchAll(/"([^"]+)"/g)) map.set(h[1], m[1]);
  }
  if (map.size < 60) {
    throw new Error(`extraction failed for bankHeaders: found ${map.size}, expected 60+`);
  }
  return map;
}

const bankHeaders = extractHeaderMap(senderSrc);
const commercialHeaders = new Set(extractStringList(senderSrc, 'commercialHeaders', 30));

export function classifySender(sender) {
  const raw = (sender || '').trim();
  if (!raw) return { trust: 'ABSENT', header: null, bankKey: null, promo: false };
  if (/^[\d+ -]+$/.test(raw)) return { trust: 'UNTRUSTED', header: null, bankKey: null, promo: false };

  const upper = raw.toUpperCase();
  let header = null;
  let category = null;
  const dlt = dltFormat.exec(upper);
  if (dlt) {
    header = dlt[2];
    category = dlt[3] || null;
  } else if (bareHeader.test(upper)) {
    header = upper;
  } else {
    return { trust: 'UNTRUSTED', header: null, bankKey: null, promo: false };
  }

  const bankKey = bankHeaders.get(header) || null;
  const trust = bankKey ? 'BANK' : commercialHeaders.has(header) ? 'COMMERCIAL' : 'UNTRUSTED';
  return { trust, header, bankKey, promo: category === 'P' };
}

// ------------------------------------------------------------- TransactionParser

const parserSrc = source('TransactionParser');

/** Kotlin `private const val NAME = 42` -> { NAME: 42 } */
function extractIntConsts(text) {
  const out = {};
  for (const m of text.matchAll(/private const val (\w+)\s*=\s*(-?\d+)/g)) {
    out[m[1]] = Number(m[2]);
  }
  return out;
}

export const weights = extractIntConsts(parserSrc);

for (const key of [
  'BASE',
  'WEIGHT_BANK_SENDER',
  'WEIGHT_COMMERCIAL_SENDER',
  'WEIGHT_REFERENCE',
  'WEIGHT_ACCOUNT',
  'WEIGHT_NAMED_PARTY',
  'WEIGHT_CHANNEL_PARTY',
  'PENALTY_PROMOTIONAL_HEADER',
]) {
  if (!(key in weights)) {
    throw new Error(`TransactionParser confidence weight not found: ${key}`);
  }
}

/**
 * The weights are documented as summing to exactly 100 for a fully corroborated
 * message. Asserting it here keeps the comment from drifting away from the arithmetic
 * beneath it, which would leave a "confidence" that silently never reaches certainty.
 */
export const bestPossibleScore =
  weights.BASE +
  weights.WEIGHT_BANK_SENDER +
  weights.WEIGHT_REFERENCE +
  weights.WEIGHT_ACCOUNT +
  weights.WEIGHT_NAMED_PARTY;

if (bestPossibleScore !== 100) {
  throw new Error(
    `confidence weights sum to ${bestPossibleScore}, not 100 — the doc comment in ` +
      `TransactionParser.kt no longer matches the constants beneath it.`,
  );
}

function confidence(identity, party, accountLast4, reference) {
  let score = weights.BASE;
  if (identity.trust === 'BANK') score += weights.WEIGHT_BANK_SENDER;
  else if (identity.trust === 'COMMERCIAL') score += weights.WEIGHT_COMMERCIAL_SENDER;
  if (reference !== null) score += weights.WEIGHT_REFERENCE;
  if (accountLast4 !== null) score += weights.WEIGHT_ACCOUNT;
  if (party) score += party.channelOnly ? weights.WEIGHT_CHANNEL_PARTY : weights.WEIGHT_NAMED_PARTY;
  if (identity.promo) score -= weights.PENALTY_PROMOTIONAL_HEADER;
  return Math.max(0, Math.min(100, score));
}

export function normalizeWhitespace(body) {
  return body
    .slice(0, 4000)
    .replace(/\r/g, '\n')
    .replace(/[ \t ]+/g, ' ')
    .replace(/\n{2,}/g, '\n')
    .trim();
}

export function parseSms(sender, body) {
  return parseBody(classifySender(sender), body, 'sms');
}

/**
 * The channel-independent half of TransactionParser.parse.
 *
 * Split out so the notification path below runs the *same* code rather than a
 * second copy of it — a mirror whose two channels could drift apart would be
 * worse than no mirror, since it would report green while the shipped parser
 * treated the two inputs differently.
 */
export function parseBody(identity, body, channel) {
  const text = normalizeWhitespace(body);
  const classification = classify(text);

  if (classification.kind === 'NOT_FINANCIAL') {
    return { outcome: 'NOT_A_TRANSACTION', reason: classification.reason };
  }
  if (classification.kind === 'UNCLEAR') {
    return { outcome: 'UNRECOGNIZED', reason: 'no movement verb matched' };
  }

  const amountPaise = extractAmount(text);
  if (amountPaise === null) {
    return { outcome: 'UNRECOGNIZED', reason: 'amount could not be isolated' };
  }

  const party = counterparty(text);
  const last4 = accountLast4(text);
  const ref = referenceNumber(text);
  return {
    outcome: 'PARSED',
    amountPaise,
    movement: classification.movement,
    accountLast4: last4,
    counterparty: party ? party.name : null,
    channelOnly: party ? party.channelOnly : false,
    via: party ? party.via : 'amount-only',
    ref,
    vpa: vpa(text),
    bankKey: identity.bankKey,
    trust: identity.trust,
    confidence: confidence(identity, party, last4, ref),
    template: [
      channel,
      identity.bankKey ?? identity.header ?? 'unknown',
      classification.movement,
      party ? party.via : 'amount-only',
    ].join('/'),
  };
}

// ------------------------------------------------------------- NotificationParser

const notifSrc = source('NotificationParser');

function extractWatchedApps(text) {
  const body = declarationBody(text, 'watchedApps');
  const out = [];
  for (const m of body.matchAll(/WatchedApp\(\s*"([^"]+)",\s*"([^"]+)",\s*"([^"]+)"\s*\)/g)) {
    out.push({ packageName: m[1], key: m[2], label: m[3] });
  }
  if (out.length < 4) {
    throw new Error(`extraction failed for watchedApps: found ${out.length}, expected 4+`);
  }
  return out;
}

export const notification = {
  watchedApps: extractWatchedApps(notifSrc),
  inFlight: group(notifSrc, 'inFlightPatterns', {}, 5),
};

/** Mirrors NotificationParser.composeBody. */
export function composeNotificationBody(snapshot) {
  const candidates = [
    snapshot.title,
    snapshot.bigText,
    snapshot.text,
    snapshot.subText,
    snapshot.infoText,
  ].filter((v) => v !== null && v !== undefined);

  const accepted = [];
  const keys = [];
  for (const candidate of candidates) {
    const fragment = normalizeWhitespace(candidate);
    if (!fragment.trim()) continue;
    const key = fragment.toLowerCase();
    if (keys.some((k) => k.includes(key))) continue;
    const subsumedAt = keys.findIndex((k) => key.includes(k));
    if (subsumedAt >= 0) {
      accepted[subsumedAt] = fragment;
      keys[subsumedAt] = key;
    } else {
      accepted.push(fragment);
      keys.push(key);
    }
  }
  return accepted.join('\n');
}

/**
 * Mirrors NotificationParser.read. Returns null for "ignore outright" — which the
 * corpus asserts explicitly, because a silent null is exactly how a capture channel
 * goes dead without anyone noticing.
 */
export function readNotification(snapshot) {
  const app = notification.watchedApps.find((a) => a.packageName === snapshot.packageName);
  if (!app) return null;
  if (snapshot.isOngoing || snapshot.isGroupSummary) return null;

  const body = composeNotificationBody(snapshot);
  if (!body.trim()) return null;
  if (!containsAmount(body)) return null;
  if (anyMatch(notification.inFlight, body)) return null;

  const identity = { trust: 'COMMERCIAL', header: app.key, bankKey: null, promo: false };
  return { app, body, result: parseBody(identity, body, 'notif') };
}

export const extractionSummary = {
  amountVerbAnchors: amount.verbAnchored.length,
  balanceClauses: amount.balanceClauses.length,
  classifierGroups: Object.keys(classifier).length,
  counterpartyPatterns: fields.counterpartyPatterns.length,
  bankHeaders: bankHeaders.size,
  commercialHeaders: commercialHeaders.size,
  watchedApps: notification.watchedApps.length,
  inFlightPatterns: notification.inFlight.length,
};
