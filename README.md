# AI Business Command Center

Native Android (Kotlin + Jetpack Compose + Material 3) all-in-one business command center for:
- Multi-workspace CRM & due-ledger reminders (Google Sheets + Google Contacts + WhatsApp)
- Product catalog driven AI content studio (reference image -> promo image/banner/caption/voice)
- Social media scheduling and analytics/screen analysis (FB/IG/YouTube)
- BYOK API vault with provider routing and daily automation via WorkManager

## Highlights
- **Architecture:** Clean Architecture / MVVM, modular packages (`data`, `domain`, `ui`, `security`, `integrations`, `workers`, `di`)
- **Local-first:** Room cache for workspaces, dues, products, scheduled posts, audit logs
- **Security:** EncryptedSharedPreferences-backed API key vault (Android Keystore)
- **Automation:** WorkManager daily scheduler + morning briefing notifications
- **Integrations:** Google Sheets (API/Webhook), Google Contacts, Google Calendar, WhatsApp Web QR session container / bridge
- **CI/CD:** GitHub Actions builds debug APK on push to `main`

## Project structure
See `docs/` notes in code and the package layout under `app/src/main/java/com/royenterprise/aibusiness/`.

## Build locally
```bash
# Requires JDK 17 and Android SDK
gradle assembleDebug
# or if you have wrapper installed
./gradlew assembleDebug
```

APK output: `app/build/outputs/apk/debug/`

## GitHub Actions
Workflow: `.github/workflows/build-apk.yml`
- Triggers on push/PR to `main` and manual dispatch
- Uploads `ai-business-command-center-debug-apk` artifact

## Configuration (in-app)
1. Open **Settings** → add API keys (Gemini/OpenAI-compatible/Image/Video/ElevenLabs) in the API Vault.
2. Create/switch **Workspace** (e.g., Roy Enterprise / Nirmal Roy).
3. Add Google Sheet ID/URL and tab names (Due Ledger + Product Catalog) per workspace.
4. Connect WhatsApp via QR (WebView session) or configure a bridge endpoint.
5. Grant permissions: Contacts, Calendar, Notifications, Media.

## Safety notes for WhatsApp automation
- The app defaults to **Approval-before-Send** mode.
- Auto-send (if enabled) uses daily caps and randomized delays.
- Respect WhatsApp terms and local regulations; use reminders responsibly.

## Modules
- `security/` — `ApiKeyVault`, `AiProviderRouter`
- `integrations/` — Google Sheets, Contact matcher, Calendar, WhatsApp session/queue
- `workers/` — `DailySchedulerWorker`, reminder worker, scheduler
- `ui/` — Compose Material 3 screens: Dashboard, CRM & Dues, Products & Studio, Social & Auto, Settings

## License
Private / owner-defined (add your license before publishing).
