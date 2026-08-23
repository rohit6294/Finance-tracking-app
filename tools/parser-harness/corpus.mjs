/**
 * Corpus of real-shaped Indian bank and UPI messages.
 *
 * Every fixture is here because it broke something, or because it *would* break
 * something obvious. The negative cases outnumber the positive ones on purpose: a
 * missed transaction is an annoyance the user fixes by hand, while a wrongly
 * accepted one silently corrupts the ledger and quietly destroys trust in every
 * number the app displays.
 *
 * Rule for this file: fixtures are only ever added or corrected toward reality.
 * When a test fails, the parser gets fixed — never the fixture softened to match
 * whatever the parser happens to do.
 *
 * `amount` is in paise. `null` amount on a PARSED case means "don't assert".
 */

export const corpus = [
  // ==================================================================== HDFC

  {
    id: 'hdfc-upi-sent-multiline',
    why:
      'HDFC\'s highest-volume UPI alert. Subject-less, multi-line, opens with "Sent" ' +
      'and never contains the word "debited" anywhere. Measured at 45% of a real ' +
      '2,805-message corpus, and missed entirely by intuition-written patterns.',
    sender: 'VM-HDFCBK-S',
    body: [
      'Sent Rs.765.00',
      'From HDFC Bank A/C *9021',
      'To KARAN SHARMA',
      'On 22/08/26',
      'Ref 523456789012',
      'Not You? Call 18002586161',
    ].join('\n'),
    expect: { outcome: 'PARSED', movement: 'DEBIT', amount: 76500, last4: '9021', ref: '523456789012' , counterparty: 'KARAN SHARMA', channelOnly: false, confidence: 100 },
  },
  {
    id: 'hdfc-upi-sent-vpa',
    why: 'Same template but the payee is a raw VPA, which should win over free text.',
    sender: 'VM-HDFCBK-S',
    body: [
      'Sent Rs.240.00',
      'From HDFC Bank A/C *9021',
      'To swiggy.orders@ybl',
      'On 21/08/26',
      'Ref 411223344556',
      'Not You? Call 18002586161',
    ].join('\n'),
    expect: { outcome: 'PARSED', movement: 'DEBIT', amount: 24000, vpa: 'swiggy.orders@ybl' , counterparty: 'SWIGGY ORDERS', channelOnly: false },
  },
  {
    id: 'hdfc-debit-with-balance',
    why:
      'The privacy-critical case. Rs.3,450.00 moved; Rs.42,180.55 is the balance and ' +
      'must never be extracted, stored, or reported.',
    sender: 'AD-HDFCBK',
    body:
      'Rs.3450.00 debited from HDFC Bank A/c XX1234 on 20-08-26 to VPA amazonpay@apl. ' +
      'Avl Bal Rs.42180.55. Not you? Call 18002586161',
    expect: { outcome: 'PARSED', movement: 'DEBIT', amount: 345000, last4: '1234' , counterparty: 'AMAZONPAY', channelOnly: false },
  },
  {
    id: 'hdfc-salary-credit',
    why: 'Salary inflow. Must be IN, and the closing balance must not be read as the amount.',
    sender: 'VM-HDFCBK-S',
    body:
      'Rs.62,500.00 credited to HDFC Bank A/c XX1234 on 01-08-26 by NEFT ' +
      'Ref N186212345678 INFOTECH SOLUTIONS SALARY. Avl Bal Rs.71,220.10',
    expect: { outcome: 'PARSED', movement: 'CREDIT', amount: 6250000, ref: 'N186212345678' , counterparty: 'Salary credit', channelOnly: true },
  },

  // ===================================================================== SBI

  {
    id: 'sbi-upi-debit-no-currency-token',
    why:
      'SBI writes "debited by 420.50" with no Rs./INR marker at all. A ' +
      'currency-anchored-only extractor silently misses every one of these.',
    sender: 'VK-SBIUPI-S',
    body:
      'Dear UPI user A/C X1234 debited by 420.50 on date 19Aug26 trf to SWIGGY ' +
      'Refno 523401234567. If not u? call 1800111109. -SBI',
    expect: { outcome: 'PARSED', movement: 'DEBIT', amount: 42050, last4: '1234', ref: '523401234567' , counterparty: 'SWIGGY', channelOnly: false },
  },
  {
    id: 'sbi-debit-by-transfer',
    why: 'SBI\'s "debit by transfer of" phrasing — a distinct verb form from "debited by".',
    sender: 'JD-SBIINB-S',
    body:
      'Your a/c no. XXXXXXXX1234 is debited by transfer of Rs.15000.00 on 05-08-26 ' +
      'and a/c linked to mobile 9XXXXXX210 credited (IMPS Ref no 900BALAAAMI9AAA)',
    expect: { outcome: 'PARSED', movement: 'DEBIT', amount: 1500000, ref: '900BALAAAMI9AAA' , counterparty: 'IMPS transfer', channelOnly: true },
  },
  {
    id: 'sbi-credit-alert',
    why: '"Credit Alert!" as a leading header rather than a verb in a sentence.',
    sender: 'JD-SBIUPI-S',
    body:
      'Credit Alert! Rs.5000.00 credited to A/c XX1234 on 18-08-26 through UPI ' +
      '(Ref no 523489012345) by AMIT VERMA. -SBI',
    expect: { outcome: 'PARSED', movement: 'CREDIT', amount: 500000 , counterparty: 'AMIT VERMA', channelOnly: false },
  },

  // =================================================================== ICICI

  {
    id: 'icici-debit-semicolon',
    why: 'ICICI\'s semicolon-delimited format where the payee precedes the verb.',
    sender: 'AD-ICICIB-S',
    body:
      'ICICI Bank Acct XX567 debited for Rs 1,250.00 on 17-Aug-26; RELIANCE FRESH ' +
      'credited. UPI:523412340987. Call 18002662 for dispute.',
    expect: { outcome: 'PARSED', movement: 'DEBIT', amount: 125000, last4: '567' , counterparty: 'RELIANCE FRESH', channelOnly: false },
  },
  {
    id: 'icici-card-alert-with-otp-footer',
    why:
      'THE bug this file exists for. A genuine credit-card transaction whose footer ' +
      'reads "Never share your OTP". Rejecting on the bare word "OTP" throws away ' +
      'every real ICICI card transaction while looking like a well-behaved filter.',
    sender: 'AD-ICICIB-S',
    body:
      'INR 2,499.00 spent on ICICI Bank Card XX4005 on 16-Aug-26 at MYNTRA DESIGNS. ' +
      'Avl Lmt: INR 1,47,501.00. Never share your OTP or card details with anyone.',
    expect: { outcome: 'PARSED', movement: 'DEBIT', amount: 249900, last4: '4005' , counterparty: 'MYNTRA DESIGNS', channelOnly: false },
  },
  {
    id: 'icici-card-mid-string-mask',
    why: 'Card masking in the middle of the number ("4xxx5006"), not at the front.',
    sender: 'AD-ICICIB-S',
    body:
      'Transaction of INR 899.00 done on ICICI Bank Credit Card 4xxx5006 on 15-Aug-26 ' +
      'at BOOKMYSHOW. Available Credit Limit is INR 88,101.00.',
    expect: { outcome: 'PARSED', movement: 'DEBIT', amount: 89900, last4: '5006' , counterparty: 'BOOKMYSHOW', channelOnly: false },
  },

  // ==================================================================== Axis

  {
    id: 'axis-upi-p2a-narration',
    why:
      'Axis packs reference and payee into a slash-delimited narration. Both must be ' +
      'recovered from it.',
    sender: 'AD-AXISBK-S',
    body:
      'Debit INR 500.00 A/c no. XX8821 22-08-26 UPI/P2A/523456789012/RAVI KUMAR. ' +
      'Bal INR 12,904.33. SMS BLOCK 8821 to 5676782 if not you.',
    expect: { outcome: 'PARSED', movement: 'DEBIT', amount: 50000, last4: '8821', ref: '523456789012' , counterparty: 'RAVI KUMAR', channelOnly: false },
  },
  {
    id: 'axis-upi-p2m-merchant-legal-name',
    why:
      'Merchant VPA followed by its registered legal name in brackets. The bracketed ' +
      'name is far more readable than anything derivable from the handle, and its ' +
      'original casing is kept for exactly that reason — uppercasing it would discard ' +
      'the readability that made it the preferred source. Names are therefore stored ' +
      'as written and compared case-insensitively, never normalised on the way in.',
    sender: 'AD-AXISBK-S',
    body:
      'Debit INR 320.00 A/c no. XX8821 22-08-26 UPI/P2M/523499887766 ' +
      'coffeehouse.pay@pty (Coffee House Pvt Ltd). Bal INR 12,584.33.',
    expect: { outcome: 'PARSED', movement: 'DEBIT', amount: 32000, counterparty: 'Coffee House Pvt Ltd', channelOnly: false },
  },

  // =================================================================== Kotak

  {
    id: 'kotak-sent-from',
    why: 'Kotak\'s "Sent Rs.X from Kotak Bank AC" — again no "debited".',
    sender: 'AD-KOTAKB-S',
    body:
      'Sent Rs.1,100.00 from Kotak Bank AC X7788 to priya.n@okhdfcbank on 22-08-26. ' +
      'UPI Ref 523477665544. Not you, https://kotak.com/fraud',
    expect: { outcome: 'PARSED', movement: 'DEBIT', amount: 110000, last4: '7788' , counterparty: 'PRIYA N', channelOnly: false },
  },
  {
    id: 'kotak-received',
    why: 'Inbound UPI on Kotak.',
    sender: 'AD-KOTAKB-S',
    body:
      'Received Rs.2,000.00 in your Kotak Bank AC X7788 from 9876543210@ybl on 22-08-26. ' +
      'UPI Ref 523400112233.',
    expect: { outcome: 'PARSED', movement: 'CREDIT', amount: 200000 , counterparty: 'UPI payment', channelOnly: true },
  },

  // ============================================================ Bank of Baroda

  {
    id: 'bob-dr-from',
    why:
      'Bank of Baroda writes "Rs.55.00 Dr. from A/C" — the amount PRECEDES the ' +
      'direction marker, which is why "dr"/"cr" are useless as amount anchors and ' +
      'have to be handled as direction markers instead.',
    sender: 'VM-BOBTXN-S',
    body:
      'Rs.55.00 Dr. from A/C XXXX4455 and Cr. to zomato@paytm. Total Bal:Rs.8120.40CR. ' +
      'Avlbl Amt:Rs.8120.40(21-08-2026 19:44:02) - Bank of Baroda',
    expect: { outcome: 'PARSED', movement: 'DEBIT', amount: 5500, last4: '4455' , counterparty: 'ZOMATO', channelOnly: false },
  },

  // ============================================================== auto-debits

  {
    id: 'autopay-emandate-success',
    why:
      'A REAL debit that contains the phrase "E-mandate". Hard-rejecting on the word ' +
      '"mandate" kills every subscription payment the user actually made. Future ' +
      'tense — not the word itself — is the correct discriminator.',
    sender: 'AD-HDFCBK-S',
    body:
      'AutoPay (E-mandate) Success! Rs.499.00 debited from HDFC Bank A/c XX1234 on ' +
      '10-08-26 for NETFLIX SUBSCRIPTION. UPI Ref 523410101010.',
    expect: { outcome: 'PARSED', movement: 'DEBIT', amount: 49900 , counterparty: 'NETFLIX SUBSCRIPTION', channelOnly: false },
  },
  {
    id: 'jio-autopay-received',
    why:
      'A merchant phrases the user\'s outgoing autopay as money THEY received. Reads ' +
      'like a credit; is a debit.',
    sender: 'VM-JIOPAY-S',
    body:
      'Payment of Rs.73.76 has been received for your Jio number 9876543210 via ' +
      'JioAutoPay. Txn ID 523499001122.',
    expect: { outcome: 'PARSED', movement: 'DEBIT', amount: 7376 , counterparty: null, channelOnly: false },
  },
  {
    id: 'emandate-prenotice-future',
    why:
      'The pre-notice for the SAME subscription, arriving days earlier. Identical to a ' +
      'real debit apart from the tense. Booking it double-counts every subscription, ' +
      'every month, forever.',
    sender: 'AD-HDFCBK-P',
    body:
      'Rs.649.00 will be debited towards NETFLIX on 07-09-26 from your HDFC Bank A/c ' +
      'XX1234 as per your e-mandate. To cancel, visit hdfcbank.com',
    expect: { outcome: 'NOT_A_TRANSACTION', reason: 'not yet due' },
  },
  {
    id: 'si-reminder',
    why: 'Standing-instruction reminder. No money has moved.',
    sender: 'AD-ICICIB-P',
    body:
      'Dear Customer, Rs.2,500.00 is due on 25-08-26 towards your SIP. Kindly maintain ' +
      'sufficient balance in ICICI Bank Acct XX567.',
    expect: { outcome: 'NOT_A_TRANSACTION', reason: 'not yet due' },
  },

  // ======================================================== card bill payments

  {
    id: 'card-bill-payment-credited',
    why:
      'Paying the card bill. Phrased as a credit, so a naive direction test books a ' +
      'whole card bill as income. Every individual swipe was already an expense, so ' +
      'this must net to zero, not add to either side.',
    sender: 'AD-HDFCBK-S',
    body:
      'Payment of Rs.18,450.00 received towards your HDFC Bank Credit Card XX7009. ' +
      'Thank you. Total Amount Due is now Rs.0.00.',
    expect: { outcome: 'NOT_A_TRANSACTION', reason: 'statement' },
  },
  {
    id: 'card-bill-payment-plain',
    why: 'The same event without any "amount due" wording, so it must route as CARD_BILL_PAYMENT.',
    sender: 'AD-ICICIB-S',
    body:
      'Rs.9,300.00 has been credited to your ICICI Bank Credit Card XX4005 on 12-08-26. ' +
      'Ref 523433221100.',
    expect: { outcome: 'PARSED', movement: 'CARD_BILL_PAYMENT', amount: 930000 , counterparty: null, channelOnly: false },
  },

  // ========================================================= refunds/reversals

  {
    id: 'refund-credit',
    why: 'A genuine merchant refund is real income back, distinct from a bill payment.',
    sender: 'AD-HDFCBK-S',
    body:
      'Rs.1,299.00 refunded to your HDFC Bank Card XX7009 by MYNTRA on 14-08-26. ' +
      'Ref 523455443322.',
    expect: { outcome: 'PARSED', movement: 'CREDIT', amount: 129900 , counterparty: 'MYNTRA', channelOnly: false },
  },
  {
    id: 'reversal',
    why:
      'A failed ATM withdrawal being reversed. Must net against the original debit, ' +
      'not read as fresh income.',
    sender: 'VM-HDFCBK-S',
    body:
      'Transaction of 2000.00 on HDFC Bank Card XX7009 has been reversed and credited ' +
      'to your account on 13-08-26.',
    expect: { outcome: 'PARSED', movement: 'REVERSAL', amount: 200000 , counterparty: null, channelOnly: false },
  },

  // ============================================================ self-transfers

  {
    id: 'wallet-load',
    why: 'Moving own money into a wallet. Not spending.',
    sender: 'VM-PAYTM-S',
    body: 'Your Paytm Wallet has been loaded with Rs.1,000.00 from HDFC Bank A/c XX1234.',
    expect: { outcome: 'PARSED', movement: 'SELF_TRANSFER', amount: 100000 , counterparty: 'Wallet', channelOnly: true },
  },

  // ================================================================ ATM / cash

  {
    id: 'atm-withdrawal',
    why:
      'Cash out. There is no counterparty at all, so the parser must fall back to a ' +
      'channel label rather than returning nothing and rendering a blank review card.',
    sender: 'VM-SBIINB-S',
    body:
      'Rs.5000.00 withdrawn from A/c XX1234 at ATM SBI ANDHERI on 22-08-26. ' +
      'Avl Bal Rs.18,220.00',
    expect: { outcome: 'PARSED', movement: 'DEBIT', amount: 500000 , counterparty: 'SBI ANDHERI', channelOnly: false },
  },

  // ==================================================================== OTPs

  {
    id: 'otp-plain',
    why: 'The single most common bank SMS. Contains a number and the word "txn".',
    sender: 'VM-HDFCBK-T',
    body:
      '4821 is the OTP for your txn of Rs.2,499.00 at MYNTRA on HDFC Bank Card XX7009. ' +
      'Valid for 5 mins. Do not share.',
    expect: { outcome: 'NOT_A_TRANSACTION', reason: 'OTP' },
  },
  {
    id: 'otp-colon-form',
    why: 'The other OTP shape, code after the label.',
    sender: 'VK-SBIINB-T',
    body: 'OTP: 738291 for your UPI registration. Rs.1.00 will be debited. -SBI',
    expect: { outcome: 'NOT_A_TRANSACTION', reason: 'OTP' },
  },
  {
    id: 'otp-verification-code',
    why: 'Same class, different noun.',
    sender: 'AD-ICICIB-T',
    body: 'Your verification code is 55219. Never share it with anyone. Amount Rs.5,000.00.',
    expect: { outcome: 'NOT_A_TRANSACTION', reason: 'OTP' },
  },

  // ============================================================ spend digests

  {
    id: 'spend-digest-monthly',
    why:
      'Contains a real verb AND a real amount. Booking it adds a phantom expense the ' +
      'size of the entire month.',
    sender: 'AD-HDFCBK-P',
    body:
      'Hi Rinal, you spent Rs.24,500.00 this month on your HDFC Bank Card XX7009. ' +
      'View your spend analysis on the app.',
    expect: { outcome: 'NOT_A_TRANSACTION', reason: 'spend digest' },
  },
  {
    id: 'spend-digest-days',
    why: 'The rolling-window variant.',
    sender: 'AD-ICICIB-P',
    body: 'You have spent INR 8,200.00 in the last 30 days across 14 transactions.',
    expect: { outcome: 'NOT_A_TRANSACTION', reason: 'spend digest' },
  },

  // ========================================================== statements/limits

  {
    id: 'card-statement',
    why: 'Statement generation. Informational.',
    sender: 'AD-HDFCBK-P',
    body:
      'Your HDFC Bank Credit Card statement for Aug 2026 is ready. Total Amount Due ' +
      'Rs.18,450.00, Minimum Amount Due Rs.925.00, Due Date 05-09-26.',
    expect: { outcome: 'NOT_A_TRANSACTION', reason: 'statement' },
  },
  {
    id: 'limit-increase',
    why: 'A limit change is not money moving.',
    sender: 'AD-ICICIB-P',
    body: 'Good news! Your credit limit has been increased to Rs.3,00,000.00.',
    expect: { outcome: 'NOT_A_TRANSACTION', reason: 'statement' },
  },
  {
    id: 'sip-units-allotted',
    why:
      'The fund house confirms the SIP; the bank already sent its own debit SMS for ' +
      'the same money. Accepting both double-counts every SIP.',
    sender: 'VM-CAMSMF-S',
    body:
      'Units allotted for your SIP of Rs.5,000.00 in AXIS BLUECHIP FUND. Folio No ' +
      '12345678/90. NAV Rs.62.4120.',
    expect: { outcome: 'NOT_A_TRANSACTION', reason: 'statement' },
  },

  // ============================================================== balance info

  {
    id: 'balance-enquiry',
    why:
      'A balance reply. There is no transaction here at all, and the balance figure ' +
      'must never surface as an amount.',
    sender: 'VM-HDFCBK-S',
    body: 'Your HDFC Bank A/c XX1234 balance is Rs.42,180.55 as on 22-08-26 18:30.',
    expect: { outcome: 'NOT_A_TRANSACTION' },
  },

  // ================================================================== failures

  {
    id: 'failed-txn',
    why: 'Declined payment. No net movement.',
    sender: 'AD-HDFCBK-S',
    body:
      'Your transaction of Rs.4,999.00 on HDFC Bank Card XX7009 at FLIPKART has failed. ' +
      'No amount has been debited.',
    expect: { outcome: 'NOT_A_TRANSACTION', reason: 'failed transaction' },
  },
  {
    id: 'insufficient-balance',
    why: 'Same class, different cause.',
    sender: 'VK-SBIUPI-S',
    body: 'Your UPI payment of Rs.1,200.00 was declined due to insufficient balance. -SBI',
    expect: { outcome: 'NOT_A_TRANSACTION', reason: 'failed transaction' },
  },
  {
    id: 'cheque-bounced',
    why: 'A dishonoured cheque is not an outflow.',
    sender: 'VM-HDFCBK-S',
    body: 'Cheque no. 000123 for Rs.25,000.00 deposited in A/c XX1234 returned unpaid.',
    expect: { outcome: 'NOT_A_TRANSACTION', reason: 'failed transaction' },
  },

  // ========================================================== collect requests

  {
    id: 'collect-request',
    why:
      'Someone is ASKING to be paid. Reads like an outgoing payment; nothing has moved. ' +
      'Booking it invents an expense the user never made.',
    sender: 'VM-PHONPE-S',
    body: 'KARAN SHARMA has requested Rs.500.00 via UPI. Approve the request in PhonePe.',
    expect: { outcome: 'NOT_A_TRANSACTION', reason: 'collect request' },
  },

  // ================================================================ promotions

  {
    id: 'promo-loan-offer',
    why:
      'The dominant false-positive class by rupee volume. In a published 3,309-message ' +
      'corpus, phantom promo amounts totalled more than every real debit combined.',
    sender: 'AD-HDFCBK-P',
    body:
      'Congratulations Rinal! You are pre-approved for a personal loan of Rs.5,00,000.00 ' +
      'at lowest interest. Apply now: https://bit.ly/hdfcloan',
    expect: { outcome: 'NOT_A_TRANSACTION', reason: 'promotion' },
  },
  {
    id: 'promo-discount',
    why:
      '"Rs.500 off" shares tokens with real alerts, so it can only be rejected when no ' +
      'movement verb is present anywhere in the message.',
    sender: 'AD-SWIGGY-P',
    body: 'Flat Rs.500 off on orders above Rs.999. Use coupon SAVE500. Hurry, limited time!',
    expect: { outcome: 'NOT_A_TRANSACTION', reason: 'promotion' },
  },
  {
    id: 'promo-cashback-no-verb',
    why: 'Cashback advertising with no movement verb.',
    sender: 'VM-PAYTM-P',
    body: 'Get upto Rs.200 cashback on your next recharge. T&C apply.',
    expect: { outcome: 'NOT_A_TRANSACTION', reason: 'promotion' },
  },
  {
    id: 'real-cashback-credit',
    why:
      'The counter-case that makes "cashback" a soft reject rather than a hard one: ' +
      'this cashback genuinely arrived and is real income.',
    sender: 'VM-PAYTM-S',
    body: 'Rs.25.00 cashback credited to your Paytm Wallet for your recharge. Ref 523488776655.',
    expect: { outcome: 'PARSED', amount: 2500 , counterparty: 'Wallet', channelOnly: true },
  },

  // ================================================================== unclear

  {
    id: 'unknown-financial-shape',
    why:
      'Financial-looking, amount present, no recognised verb. Must surface as ' +
      'UNRECOGNIZED so a changed bank template becomes a visible gap in Settings ' +
      'rather than months of quietly missing transactions.',
    sender: 'AD-YESBNK-S',
    body: 'Txn alert: INR 750.00 processed on your Yes Bank account XX3344 on 22-08-26.',
    expect: { outcome: 'UNRECOGNIZED' },
  },
];

/** Sender-classification fixtures, kept separate since they exercise no message body. */
export const senderCorpus = [
  { sender: 'VM-HDFCBK-S', trust: 'BANK', bankKey: 'HDFC', why: 'standard DLT header' },
  { sender: 'AD-HDFCBK', trust: 'BANK', bankKey: 'HDFC', why: 'no category suffix' },
  { sender: 'JD-SBIUPI-S', trust: 'BANK', bankKey: 'SBI', why: 'SBI UPI-specific header' },
  { sender: 'VK-SBIINB-T', trust: 'BANK', bankKey: 'SBI', why: 'SBI netbanking header' },
  { sender: 'AD-AXISBK-S', trust: 'BANK', bankKey: 'AXIS', why: 'Axis' },
  {
    sender: 'AX-SOMETHG-S',
    trust: 'UNTRUSTED',
    bankKey: null,
    why: 'AX- is a telecom operator prefix, NOT Axis Bank. Matching the prefix would trust any sender routed by that operator.',
  },
  {
    sender: 'AD-SBIOFFERS-P',
    trust: 'UNTRUSTED',
    bankKey: null,
    why: 'Prefix-matching "SBI" would wrongly claim this marketing header as the bank.',
  },
  { sender: 'VM-PHONPE-S', trust: 'COMMERCIAL', bankKey: null, why: 'wallet, not a bank' },
  { sender: '9876543210', trust: 'UNTRUSTED', bankKey: null, why: 'a person texting' },
  { sender: '', trust: 'ABSENT', bankKey: null, why: 'notification or manual entry' },
  { sender: 'AD-HDFCBK-P', trust: 'BANK', bankKey: 'HDFC', promo: true, why: 'bank, self-declared promotional' },
];

/**
 * Amount-extraction fixtures. Every one of these has a balance in it, and every
 * expectation is the transacted amount — never the balance. This is the app's
 * central privacy promise expressed as tests.
 */
export const balanceCorpus = [
  { body: 'Rs.500.00 debited. Avl Bal Rs.42180.55', amount: 50000, why: 'canonical Avl Bal' },
  { body: 'Rs.500.00 debited. AvlBal:Rs2450.60', amount: 50000, why: 'no spaces at all' },
  { body: 'Rs.500.00 debited. Avbl bal Rs. 9,999.99', amount: 50000, why: 'Avbl spelling' },
  { body: 'Rs.55.00 Dr. Total Bal:Rs.8120.40CR', amount: 5500, why: 'Total Bal with CR suffix' },
  { body: 'Rs.55.00 Dr. Avlbl Amt:Rs.8120.40', amount: 5500, why: 'Avlbl Amt' },
  { body: 'INR 2499.00 spent. Avl Lmt: INR 1,47,501.00', amount: 249900, why: 'card available limit' },
  { body: 'INR 899.00 done. Available Credit Limit is INR 88,101.00', amount: 89900, why: 'spelled-out limit' },
  { body: 'Rs.500 debited. Remaining balance Rs.10,000', amount: 50000, why: 'Remaining balance' },
  { body: 'Rs.500 debited. Closing balance is Rs.10,000', amount: 50000, why: 'Closing balance' },
  { body: 'Rs.500 debited. Updated balance: Rs.10,000', amount: 50000, why: 'Updated balance' },
  {
    body: 'Rs.500.00 debited from a/c XX1234 on 22-08-26',
    amount: 50000,
    why: 'A date must never be read as an amount. "22-08-26" contains three parseable numbers.',
  },
  {
    body: 'Rs.1,49,999.00 credited to a/c XX1234',
    amount: 14999900,
    why: 'Indian lakh comma grouping',
  },
];
