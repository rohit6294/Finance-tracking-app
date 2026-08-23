/**
 * Notification fixtures for the second capture channel.
 *
 * These are shaped the way the UPI apps actually post: the sentence is split across
 * `title` and `text`, sometimes with an expanded `bigText` repeating part of it, and
 * the wording is nothing like a bank's. Four of the fixtures below correspond to real
 * bugs found while writing the listener — a bare "Paid ₹120" title carried no verb any
 * pattern recognised, "Karan sent you ₹500" was read as an outgoing payment, a branded
 * wallet top-up was booked as income, and the payer's name in a title-first sentence
 * was not extracted at all.
 *
 * `expect.outcome: 'IGNORED'` means the parser must return null — store nothing, learn
 * nothing. It is asserted explicitly rather than left implicit, because returning null
 * for everything is exactly how a capture channel dies unnoticed.
 *
 * Same rule as the message corpus: fixtures are only ever corrected toward reality.
 */
export const notificationCorpus = [
  {
    id: 'phonepe-paid-split-title',
    why: 'PhonePe puts the outcome in the title and the whole sentence in the text.',
    notification: {
      packageName: 'com.phonepe.app',
      title: 'Payment Successful',
      text: '₹500 paid to Karan Sharma',
    },
    expect: {
      outcome: 'PARSED',
      movement: 'DEBIT',
      amount: 50000,
      counterparty: 'Karan Sharma',
      channelOnly: false,
      // 25 base + 12 commercial sender + 15 named party. No account number and no UTR,
      // which a payment app never includes — so a notification-only capture is
      // legitimately less corroborated than a bank SMS and ranks lower in the inbox.
      confidence: 52,
    },
  },
  {
    id: 'paytm-bare-verb-title',
    why:
      'Real bug. Paytm splits it as title "Paid ₹120" / text "to Chai Point", so ' +
      'neither fragment contains the adjacent "paid to" that every bank writes. With ' +
      'no bare verb-plus-currency rule this came out UNRECOGNIZED — an ordinary ' +
      'payment landing in the "parser is broken" list.',
    notification: {
      packageName: 'net.one97.paytm',
      title: 'Paid ₹120',
      text: 'to Chai Point',
    },
    expect: {
      outcome: 'PARSED',
      movement: 'DEBIT',
      amount: 12000,
      counterparty: 'Chai Point',
      channelOnly: false,
    },
  },
  {
    id: 'gpay-payer-first-credit',
    why:
      'Real bug, and the worst kind: "Karan Sharma sent you ₹1,200" was read as money ' +
      'going OUT to Karan, because "sent" is a debit verb everywhere else. Requiring ' +
      '"you" straight after the verb is what separates the two directions.',
    notification: {
      packageName: 'com.google.android.apps.nbu.paisa.user',
      title: 'Karan Sharma sent you ₹1,200',
      text: 'Tap to view details',
    },
    expect: {
      outcome: 'PARSED',
      movement: 'CREDIT',
      amount: 120000,
      counterparty: 'Karan Sharma',
      channelOnly: false,
    },
  },
  {
    id: 'gpay-paid-you-stays-credit',
    why:
      'The guard on the fix above. "paid" followed by a currency token is a debit, so ' +
      '"Karan paid you ₹500" must not match it — the word "you" sitting between them ' +
      'is the only thing keeping this an inbound payment.',
    notification: {
      packageName: 'com.google.android.apps.nbu.paisa.user',
      title: 'Karan paid you ₹500',
    },
    expect: {
      outcome: 'PARSED',
      movement: 'CREDIT',
      amount: 50000,
      counterparty: 'Karan',
      channelOnly: false,
    },
  },
  {
    id: 'phonepe-received-from',
    why: 'The other inbound phrasing, where the payer follows "from".',
    notification: {
      packageName: 'com.phonepe.app',
      title: 'Payment Received',
      text: '₹2,000 received from Amit Verma',
    },
    expect: {
      outcome: 'PARSED',
      movement: 'CREDIT',
      amount: 200000,
      counterparty: 'Amit Verma',
      channelOnly: false,
    },
  },
  {
    id: 'paytm-wallet-topup',
    why:
      'Real bug. A top-up moves your own money from bank to wallet and nets to zero, ' +
      'but the brand name in "added to your Paytm Wallet" broke the self-transfer rule ' +
      'and the generic "added to your" credit rule claimed it instead — inflating the ' +
      'month of income by every top-up ever made.',
    notification: {
      packageName: 'net.one97.paytm',
      title: '₹1,000 added to your Paytm Wallet',
    },
    expect: {
      outcome: 'PARSED',
      movement: 'SELF_TRANSFER',
      amount: 100000,
      counterparty: 'Wallet',
      channelOnly: true,
    },
  },
  {
    id: 'gpay-merchant-debit',
    why: 'Merchant payment with the whole sentence in the title.',
    notification: {
      packageName: 'com.google.android.apps.nbu.paisa.user',
      title: '₹250 paid to Zomato',
      text: 'Tap to view details',
    },
    expect: {
      outcome: 'PARSED',
      movement: 'DEBIT',
      amount: 25000,
      counterparty: 'Zomato',
      channelOnly: false,
    },
  },
  {
    id: 'phonepe-bigtext-supersedes-text',
    why:
      'Apps set both text and bigText, with bigText the fuller copy. The composer must ' +
      'keep the longer one and drop the truncated duplicate — otherwise the payee is ' +
      'read from the shortened copy and "KARAN SHARMA" is filed as "KARAN".',
    notification: {
      packageName: 'com.phonepe.app',
      title: 'Payment Successful',
      text: '₹500 paid to KARAN',
      bigText: '₹500 paid to KARAN SHARMA via UPI',
    },
    expect: {
      outcome: 'PARSED',
      movement: 'DEBIT',
      amount: 50000,
      counterparty: 'KARAN SHARMA',
      channelOnly: false,
      bodyLines: 2,
    },
  },
  {
    id: 'notif-in-flight-paying',
    why:
      'Posted a second before the completed one and then overwritten in place. It has ' +
      'an amount and a payee but the money has not moved, and "Paying" is not a verb ' +
      'the classifier knows — so storing it would file a successful payment in the ' +
      'unrecognised list and make a working parser look broken.',
    notification: {
      packageName: 'com.phonepe.app',
      title: 'Paying ₹500',
      text: 'to Karan Sharma',
    },
    expect: { outcome: 'IGNORED' },
  },
  {
    id: 'notif-app-chrome',
    why:
      'A standing app prompt with no figure in it. Dropped for having no amount, which ' +
      'is what makes a keyword list of app chrome unnecessary: "Tap to view details" ' +
      'appears in genuine payment notifications and must not become a reject word, ' +
      'while this one is caught structurally.',
    notification: {
      packageName: 'com.phonepe.app',
      title: 'PhonePe',
      text: 'Scan any QR code to pay',
    },
    expect: { outcome: 'IGNORED' },
  },
  {
    id: 'notif-unwatched-package',
    why:
      'WhatsApp carries UPI payments and is deliberately kept off the allow-list: ' +
      'reading its notifications means reading every chat message that arrives. Must ' +
      'return null before any text is even composed.',
    notification: {
      packageName: 'com.whatsapp',
      title: 'Karan Sharma',
      text: '₹500 sent',
    },
    expect: { outcome: 'IGNORED' },
  },
  {
    id: 'notif-group-summary',
    why: 'A summary restates its children, so reading it double-captures the same payment.',
    notification: {
      packageName: 'com.phonepe.app',
      title: 'PhonePe',
      text: '₹500 paid to Karan Sharma',
      isGroupSummary: true,
    },
    expect: { outcome: 'IGNORED' },
  },
  {
    id: 'notif-ongoing',
    why: 'An ongoing notification is a status display, not an event.',
    notification: {
      packageName: 'com.phonepe.app',
      title: '₹500 paid to Karan Sharma',
      isOngoing: true,
    },
    expect: { outcome: 'IGNORED' },
  },
  {
    id: 'notif-promo-with-amount',
    why:
      'Has a rupee figure, so it survives the structural checks and reaches the shared ' +
      'classifier — which must reject it on "cashback" with no movement verb present. ' +
      'Stored with its reason rather than dropped, because it did look like money.',
    notification: {
      packageName: 'com.phonepe.app',
      title: 'Get ₹50 cashback',
      text: 'on your next recharge above ₹199',
    },
    expect: { outcome: 'NOT_A_TRANSACTION', reason: 'promotion' },
  },
  {
    id: 'notif-collect-request',
    why:
      'A request for money is not money. Reaches the shared classifier and is caught by ' +
      'the same rule that catches the SMS form of it.',
    notification: {
      packageName: 'com.phonepe.app',
      title: 'Payment request',
      text: 'Karan Sharma has requested ₹300',
    },
    expect: { outcome: 'NOT_A_TRANSACTION', reason: 'collect request' },
  },
];
