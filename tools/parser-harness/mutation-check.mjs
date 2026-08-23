/**
 * Proves the notification-driven patterns pass for the right reason.
 *
 * A green corpus only says the answers came out right; it does not say which rule
 * produced them. This removes one pattern at a time from the extracted list and
 * re-parses the fixture that motivated it. If the answer does not change, the rule
 * is dead weight and something else is carrying the fixture — which means the
 * fixture is not testing what its comment claims.
 *
 * Usage:  node tools/parser-harness/mutation-check.mjs
 *
 * Patterns are located by backslash-free substrings of `Regex.source`, deliberately:
 * a regex literal written here would have to survive both the shell and the JS
 * parser, and an escaping slip turns findIndex into a silent -1. The explicit
 * index guard below is the second line of defence against exactly that.
 */
import { fields, classifier, readNotification } from './mirror.mjs';

const GPAY = 'com.google.android.apps.nbu.paisa.user';
const PAYTM = 'net.one97.paytm';

const cases = [
  {
    name: 'payer-first counterparty pattern',
    list: fields.counterpartyPatterns,
    find: (p) => p.label === 'payer-first',
    notif: { packageName: GPAY, title: 'Karan Sharma sent you ₹1,200' },
  },
  {
    name: '"(sent|paid) you" credit pattern',
    list: classifier.credit,
    find: (p) => p.re.source.includes('sent|paid)') && p.re.source.includes('you'),
    notif: { packageName: GPAY, title: 'Karan Sharma sent you ₹1,200' },
  },
  {
    name: 'bare "(sent|paid) <currency>" debit pattern',
    list: classifier.debit,
    find: (p) => p.re.source.includes('sent|paid)') && p.re.source.includes('inr'),
    notif: { packageName: PAYTM, title: 'Paid ₹120', text: 'to Chai Point' },
  },
  {
    name: 'branded-wallet self-transfer pattern',
    list: classifier.selfTransfer,
    find: (p) => p.re.source.includes('added|credited|loaded'),
    notif: { packageName: PAYTM, title: '₹1,000 added to your Paytm Wallet' },
  },
];

const show = (r) =>
  r === null
    ? 'IGNORED'
    : r.result.outcome === 'PARSED'
      ? `${r.result.movement} party="${r.result.counterparty}" via=${r.result.via}`
      : `${r.result.outcome} (${r.result.reason})`;

let ok = true;
for (const c of cases) {
  const index = c.list.findIndex(c.find);
  if (index < 0) {
    console.log(`LOOKUP FAILED  ${c.name} — the check itself is broken, not the parser`);
    ok = false;
    continue;
  }
  const before = show(readNotification(c.notif));
  const [removed] = c.list.splice(index, 1);
  const after = show(readNotification(c.notif));
  c.list.splice(index, 0, removed);

  const loadBearing = before !== after;
  if (!loadBearing) ok = false;
  console.log(`${loadBearing ? 'LOAD-BEARING' : 'REDUNDANT   '}  ${c.name}`);
  console.log(`                with:    ${before}`);
  console.log(`                without: ${after}`);
}

console.log(
  ok
    ? '\nEvery new rule changes its fixture. None passes by luck.'
    : '\nAt least one rule is redundant or the lookup is broken.',
);
process.exit(ok ? 0 : 1);
