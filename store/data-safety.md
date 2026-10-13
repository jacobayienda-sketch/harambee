# Play Console answers (Play edition)

## Data safety (App content → Data safety)
- **Does your app collect or share any of the required user data types?** No, because the developer collects nothing.
  - All records (names, phone numbers, amounts) are stored on the device.
  - There are no analytics or advertising SDKs.
  - The only network use is the optional **live sharing** feature. It is off until the user enters the address of a sharing server they run themselves; records of a shared Harambee then go to *that* server, not to the developer.
  - If Google asks, declare it as: "Personal info (name, phone number) and Financial info (purchase/payment history): shared with a service the user chooses, optional, encrypted in transit (HTTPS)".
  - Sharing (WhatsApp, files, backups) happens only when the user chooses to share, through Android's share sheet. Under Play's definitions, user-initiated transfers are not "collection".
- **Is all data encrypted in transit?** Yes. Live sharing uses HTTPS (Cloudflare Workers).
- **Can users request data deletion?** Yes: Settings → Backup & restore → Delete all, or uninstall the app.

## Permissions used (Play edition)
- `POST_NOTIFICATIONS`: reminders to share updated totals.
- `USE_BIOMETRIC`: optional app lock.
- `INTERNET`, `ACCESS_NETWORK_STATE`: optional live sharing with co-treasurers.
- `RECORD_AUDIO`: optional voice notes on receipts, requested only when the user taps "Record voice note".
- **No SMS permissions.** The `full` edition (with automatic SMS capture) is distributed outside Play.

## Other declarations
- **Ads:** No ads.
- **App access:** All features work without an account. No login needed for review.
- **Target audience:** 18+ (treasurers and committee members).
- **Content rating questionnaire:** Utility/productivity app, no violence, sexual content, gambling or user-generated public content. Expected rating: Everyone / PEGI 3.
- **Financial features declaration:** The app does not provide financial services, loans, payments or money transfers. It only keeps records the user enters.
- **Government app:** No. **News app:** No. **Health app:** No.
