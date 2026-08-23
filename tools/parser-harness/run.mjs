/**
 * Runs the corpus through the extracted patterns and reports failures.
 *
 * Usage:  node tools/parser-harness/run.mjs [--verbose]
 *
 * Exit code is the number of failures, so this can gate a commit.
 */

import {
  parseSms,
  readNotification,
  classifySender,
  extractAmount,
  counterparty,
  extractionSummary,
} from './mirror.mjs';
import { corpus, senderCorpus, balanceCorpus } from './corpus.mjs';
import { notificationCorpus } from './notification-corpus.mjs';

const verbose = process.argv.includes('--verbose');

const rupees = (paise) =>
  paise === null || paise === undefined ? 'none' : `₹${(paise / 100).toFixed(2)}`;

let failures = [];
let passes = 0;

function fail(id, why, detail) {
  failures.push({ id, why, detail });
}

/**
 * Compares one parse result against a fixture's expectations.
 *
 * Shared by the SMS and notification suites so both channels are held to the same
 * standard — in particular to the mandatory-counterparty rule below, which is the
 * assertion that catches the largest class of quiet parser rot.
 */
function compareParse(got, e) {
  const problems = [];

  if (got.outcome !== e.outcome) {
    problems.push(`outcome: expected ${e.outcome}, got ${got.outcome}` +
      (got.reason ? ` (${got.reason})` : ''));
  }

  if (e.outcome === 'PARSED' && got.outcome === 'PARSED') {
    // Declaring the counterparty is mandatory, because the field is the one the user
    // actually reads on a review card and the one most prone to quiet rot. Several
    // fixtures once passed while returning "your ICICI Bank Credit Card XX" simply
    // because they never asserted it.
    if (!('counterparty' in e)) {
      problems.push(
        `fixture must declare counterparty (use null for none) — parser returned ` +
          `${got.counterparty === null ? 'none' : `"${got.counterparty}"`}`,
      );
    }
    if (e.movement && got.movement !== e.movement) {
      problems.push(`movement: expected ${e.movement}, got ${got.movement}`);
    }
    if (e.amount != null && got.amountPaise !== e.amount) {
      problems.push(`amount: expected ${rupees(e.amount)}, got ${rupees(got.amountPaise)}`);
    }
    if (e.last4 && got.accountLast4 !== e.last4) {
      problems.push(`last4: expected ${e.last4}, got ${got.accountLast4}`);
    }
    if (e.ref && got.ref !== e.ref) {
      problems.push(`ref: expected ${e.ref}, got ${got.ref}`);
    }
    if (e.vpa && got.vpa !== e.vpa) {
      problems.push(`vpa: expected ${e.vpa}, got ${got.vpa}`);
    }
    // `'counterparty' in e` rather than a truthiness test, so a fixture can assert
    // that NO party was found. Asserting absence is the only thing that stops junk
    // like "your ICICI Bank Credit Card" from quietly creeping back in.
    if ('counterparty' in e) {
      const want = e.counterparty ?? null;
      const have = got.counterparty ?? null;
      const show = (v) => (v === null ? 'none' : `"${v}"`);
      if (have !== want) {
        problems.push(`counterparty: expected ${show(want)}, got ${show(have)} (via ${got.via})`);
      }
    }
    if ('channelOnly' in e && got.channelOnly !== e.channelOnly) {
      problems.push(`channelOnly: expected ${e.channelOnly}, got ${got.channelOnly}`);
    }
    if ('confidence' in e && got.confidence !== e.confidence) {
      problems.push(`confidence: expected ${e.confidence}, got ${got.confidence}`);
    }
  }

  if (e.outcome === 'NOT_A_TRANSACTION' && got.outcome === 'NOT_A_TRANSACTION' && e.reason) {
    if (got.reason !== e.reason) {
      problems.push(`reason: expected "${e.reason}", got "${got.reason}"`);
    }
  }

  return problems;
}

function describe(got) {
  return got.outcome === 'PARSED'
    ? `${got.movement} ${rupees(got.amountPaise)} ` +
        `party="${got.counterparty ?? '-'}" via=${got.via} ` +
        `a/c=${got.accountLast4 ?? '-'} ref=${got.ref ?? '-'} conf=${got.confidence}`
    : got.reason;
}

// ------------------------------------------------------------------ messages

for (const c of corpus) {
  const got = parseSms(c.sender, c.body);
  const problems = compareParse(got, c.expect);

  if (problems.length) {
    fail(c.id, c.why, problems);
  } else {
    passes++;
    if (verbose) {
      console.log(`  ok  ${c.id.padEnd(34)} ${got.outcome.padEnd(19)} ${describe(got)}`);
    }
  }
}

// ------------------------------------------------------------- notifications

for (const c of notificationCorpus) {
  const read = readNotification(c.notification);
  const problems = [];

  if (c.expect.outcome === 'IGNORED') {
    if (read !== null) {
      problems.push(
        `expected IGNORED (null), got ${read.result.outcome} on body ` +
          `${JSON.stringify(read.body)}`,
      );
    }
  } else if (read === null) {
    problems.push(`expected ${c.expect.outcome}, got IGNORED (null) — nothing was stored`);
  } else {
    problems.push(...compareParse(read.result, c.expect));
    if ('bodyLines' in c.expect) {
      const lines = read.body.split('\n').length;
      if (lines !== c.expect.bodyLines) {
        problems.push(
          `composed body should be ${c.expect.bodyLines} line(s), got ${lines}: ` +
            JSON.stringify(read.body),
        );
      }
    }
  }

  if (problems.length) {
    fail(`notif:${c.id}`, c.why, problems);
  } else {
    passes++;
    if (verbose) {
      const outcome = read === null ? 'IGNORED' : read.result.outcome;
      const extra = read === null ? '(not stored)' : `[${read.app.key}] ${describe(read.result)}`;
      console.log(`  ok  ${('notif:' + c.id).padEnd(34)} ${outcome.padEnd(19)} ${extra}`);
    }
  }
}

// ------------------------------------------------------------------- senders

for (const s of senderCorpus) {
  const got = classifySender(s.sender);
  const problems = [];
  if (got.trust !== s.trust) problems.push(`trust: expected ${s.trust}, got ${got.trust}`);
  if ((got.bankKey ?? null) !== s.bankKey) {
    problems.push(`bankKey: expected ${s.bankKey}, got ${got.bankKey}`);
  }
  if (s.promo !== undefined && got.promo !== s.promo) {
    problems.push(`promo: expected ${s.promo}, got ${got.promo}`);
  }
  if (problems.length) fail(`sender:${s.sender || '(empty)'}`, s.why, problems);
  else {
    passes++;
    if (verbose) {
      console.log(
        `  ok  ${('sender:' + (s.sender || '(empty)')).padEnd(34)} ` +
          `${got.trust.padEnd(19)} bank=${got.bankKey ?? '-'}`,
      );
    }
  }
}

// ------------------------------------------------------------------ balances

for (const b of balanceCorpus) {
  const got = extractAmount(b.body);
  if (got !== b.amount) {
    fail(`balance:"${b.body.slice(0, 48)}"`, b.why, [
      `expected ${rupees(b.amount)}, got ${rupees(got)}`,
    ]);
  } else {
    passes++;
    if (verbose) console.log(`  ok  balance ${rupees(got).padEnd(14)} ${b.why}`);
  }
}

// -------------------------------------------------------------------- report

const total = passes + failures.length;

console.log('');
console.log('Patterns extracted from Kotlin source:');
for (const [k, v] of Object.entries(extractionSummary)) {
  console.log(`  ${k.padEnd(22)} ${v}`);
}
console.log('');

if (failures.length === 0) {
  console.log(`PASS  ${passes}/${total} assertions`);
} else {
  console.log(`FAIL  ${failures.length} of ${total} cases\n`);
  for (const f of failures) {
    console.log(`  ✗ ${f.id}`);
    for (const d of f.detail) console.log(`      ${d}`);
    console.log(`      why this case exists: ${f.why.replace(/\s+/g, ' ')}`);
    console.log('');
  }
}

process.exit(Math.min(failures.length, 120));
