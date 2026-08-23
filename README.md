# Gupta Finance

An offline Android finance tracker for recording spending, investments, loans and repayments without handing financial data to a cloud service.

## What it does

- Records expenses, income, investments, money lent and borrowed, repayments and transfers.
- Tracks people, what they owe you and what you owe them.
- Lets you create spending, income and investment categories.
- Captures new bank SMS messages and payment notifications from PhonePe, Google Pay, Paytm and BHIM, then asks you to review the result in one batch.
- Detects likely duplicate captures and lets you merge or keep them separately.
- Uses transparent, editable rules for suggestions; it makes no AI or network calls.
- Includes monthly category budgets, recurring bills, split bills, analysis charts, a home-screen widget and an evening review reminder.
- Supports local JSON backup/restore and CSV export.
- Locks with the phone's biometric or device credential when enabled.

## Privacy guarantees

- No `INTERNET` permission: the app cannot send ledger data to a server.
- No cloud account, login or analytics.
- No `READ_SMS` permission: it only receives new SMS messages after setup and does not import old history.
- Bank balances in message text are masked and never stored. Declare monthly income instead; the app adds up your entries.
- Android Auto Backup is disabled. Export a local backup before uninstalling or changing signing keys.

## Important capture limitations

Automatic capture is a convenience, not a replacement for review. A payment might not create an SMS or notification (for example, a self-initiated GPay payment), and a transfer to a friend is not automatically treated as a loan. Use the daily review screen to choose the correct type and category, or add it manually with the amount pad.

## Build and run

1. Install Android Studio and Android SDK platform 35 (Android 15).
2. Open this folder in Android Studio.
3. Let Gradle sync, then run the `app` configuration on a physical Android device (Android 8.0 / API 26 or newer).
4. Grant only the optional permissions you want: SMS capture, contacts and notifications.

The Gradle wrapper is included. From a Windows terminal with a JDK configured by Android Studio, use:

```powershell
.\gradlew.bat test
.\gradlew.bat assembleDebug
```

## Verification available in this workspace

There is no JVM installed in this workspace, so Android/Kotlin compilation has not been run here. The rule-parser harness is runnable with Node:

```powershell
node tools\parser-harness\run.mjs
node tools\parser-harness\mutation-check.mjs
```

The current corpus passes 81/81 assertions. Android Studio sync/build remains the final compilation check.

## Backup

Settings can create a JSON backup (restorable) or a CSV export (spreadsheet only). Restore replaces the current local ledger after showing the backup's contents. Message bodies are excluded from normal backups by default.

## License

MIT. See [LICENSE](LICENSE).
