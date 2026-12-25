# MyBook – shared expense tracker (Android)

Kotlin + Jetpack Compose app for tracking household, flatmate and trip expenses in **₹ INR**.
Data lives on the phone (Room database), with optional **Google Drive backup** (like WhatsApp).

- Package: `io.github.thangaduraiponnusamy.mybook` · minSdk 26 · targetSdk 36 (Google Play requirement)
- Repo: https://github.com/thangaduraiponnusamy/MyBook (APK built by GitHub Actions)

---

## Features

### Books & members
- **Books** = separate ledgers (e.g. Home, Flatmates, Goa trip). Each has its own members (plain names, e.g. "Durai, Thanga").
- **Rename book**: ✏️ on each book in the list, or ☰ menu → Rename book (names must be unique).
- **Delete book** requires typing the exact book name (two-step confirmation so nothing is deleted by mistake).

### Home (Dashboard)
- Gradient **Total Balance** card: Income ↙ / Expenses ↗ for the selected period.
- **Week / Month / Year** pills, then tap the period (📅 October 2026 ▾) to jump to any month (month grid with year switcher), any year, or any week (date picker). Same selector on Categories, Income, category and Reports screens.
- **Spending donut**: centre shows "₹x SPENT"; **tap a slice (or legend item)** to see that category's emoji, name, amount and %.
- **Last 5 recent transactions** with "See all".
- Yellow banner when payments are due.

### Bottom tabs
| Tab | What it shows |
|---|---|
| **Home** | Dashboard (above) |
| **Categories** | All predefined expense and income categories with period totals. Tap one to see its entries and **add a new entry with that category pre-selected** (+ button). "Edit" opens Admin. |
| **Income** | Green Total Income card, breakdown by source, income entries. + adds income. |
| **Reports** | Month / Year / All years (at least the last 5): net savings, monthly bar chart, by category, by payer. |

### Adding expenses & income
- Expense: amount (₹), title, date, category chips (with **"+ New"** to create a category inline), paid by.
- Income: amount, date, category (Salary, Business…, also editable / "+ New"), received by. No separate source/title field: the entry is named after its category.
- **Split is optional**: "Split with others" switch (off by default = payer's own expense). When on, choose who shares it equally.
- Optional receipt photo (expenses only).

### Reminders (bell icon)
| Type | Examples | Button |
|---|---|---|
| **Payment** | Rent, EMI, school fees, bills | **Mark paid** = records an expense, moves to next due date |
| **Renewal / expiry** | ATM / debit card, credit card, driving licence, passport, vehicle insurance, PUC, service, health / life insurance, FD maturity, warranty, subscription, gas cylinder, medicine, birthday, anniversary | **Renewed** = set the new expiry date |

- Each reminder: type, name, amount (optional for renewals), due / expiry date, repeat (Once / Weekly / Monthly / Yearly), **remind me N days before**, note.
- Shows under **Needs attention** (and on the bell badge + Home banner) from N days before the date.
- **Phone notification** once a day for every reminder that needs attention (Android 13+ asks for permission when you open Reminders).
- Renewal types are editable in Admin ("Renewal / expiry types"). Note field: never store card numbers, PIN or CVV.

### Admin page (☰ menu → Admin)
- **Google Drive backup** (see below).
- **Reminders**: default "remind days before" for new reminders (7) and daily notification hour (9).
- Add / edit / delete **expense, income and renewal / expiry categories** (name, emoji, colour). Used categories can't be deleted.
- Add / remove **members** (members with entries can't be removed).

### Balances & settle up (☰ menu)
- Who owes whom across all split expenses, with suggested payments and "Mark paid" settlements.

### Export
- ☰ menu → **Export to CSV (Excel)**: all entries, UTF-8 with BOM, spreadsheet-formula injection neutralised.

---

## Backup to Google Drive (like WhatsApp, no setup needed)

- Admin → **Choose backup location** → Android's "Save to" screen opens → pick **Google Drive** (or any folder) → choose account and folder → Save. MyBook creates `MyBook-backup.zip` (database + receipts) there and keeps write access.
- **Back up automatically**: Off / 15 min / Hourly / Daily / Weekly / Monthly (always visible; WorkManager, needs network). **Back up now** and **Change location** buttons, last backup time.
- **Restore from backup file** (Admin) → file picker → open Google Drive → pick `MyBook-backup.zip` → confirm → app restarts with the backup.
- **After reinstall**:
  - Android Auto Backup (`allowBackup`) may restore everything automatically.
  - If the app starts empty, MyBook asks once: **"Restore from Google Drive"** (opens the file picker) or **"Skip, start fresh"**.
- No Google sign-in, OAuth or Google Cloud project is needed: the Drive app handles the account through Android's Storage Access Framework (persisted URI permission).
- The device-only file `mybook_device.xml` (the "already asked about restore" flag) is excluded from Android backup via `res/xml/backup_rules.xml` and `data_extraction_rules.xml`.
- Restored zip entries are validated (only `db/mybook.db` and `receipts/<file>`), which blocks zip-slip.
- History: a Google-account (Drive API, `drive.appdata`) version was tried first, but it needs a Google Cloud OAuth client and a fixed signing key. It was replaced by this file-based approach.

---

## Build the APK (GitHub Actions)

The workflow `.github/workflows/build-apk.yml` runs on every push to `main` and `task/**` branches, or manually (**Actions → Build APK → Run workflow**).

| Where | How to download |
|---|---|
| **Releases** (main only) | Phone browser: `https://github.com/thangaduraiponnusamy/MyBook/releases/latest/download/MyBook.apk` (or repo → Releases) |
| Artifacts (every build) | Actions → run → `mybook-apk-<n>` (zip, needs GitHub login) |

- **Without signing secrets** → debug APK signed with a random key per build. Uninstall the previous build before installing (data is lost, so back up first and restore after).
- **With signing secrets** → release APK that installs over older versions and keeps data.

### Release signing (one-time)
1. Create a keystore on your PC (keep it safe and backed up):
   ```powershell
   keytool -genkeypair -v -keystore "$HOME\mybook-release.jks" -alias mybook -keyalg RSA -keysize 2048 -validity 10000
   ```
2. Base64 to clipboard:
   ```powershell
   [Convert]::ToBase64String([IO.File]::ReadAllBytes("$HOME\mybook-release.jks")) | Set-Clipboard
   ```
3. GitHub repo → **Settings → Secrets and variables → Actions**:

   | Secret | Value |
   |---|---|
   | `AURUM_KEYSTORE_BASE64` | clipboard content |
   | `AURUM_KEYSTORE_PASSWORD` | keystore password |
   | `AURUM_KEY_ALIAS` | `mybook` |
   | `AURUM_KEY_PASSWORD` | key password |

   (The secret names keep the old `AURUM_` prefix used by the workflow.)

---

## Publish on Google Play

| What | Where |
|---|---|
| Store texts (title, short + full description) | `play/listing/en-US/` |
| "What's new" text for each release | `play/whatsnew/whatsnew-en-US` |
| Privacy policy URL | `https://github.com/thangaduraiponnusamy/MyBook/blob/main/PRIVACY.md` |
| Build + upload | **Actions → Release to Google Play → Run workflow** (track + draft/completed) |

The app bundle (`.aab`) is signed with the release keystore above. In Play this key is the **upload key**; Google signs the app for users (Play App Signing).
The package id was changed from `com.mybook.app` to `io.github.thangaduraiponnusamy.mybook` (unique on Play). An old APK install shows up as a separate app: back up in the old app, install the new one, restore.

### One-time steps
1. Create a developer account at https://play.google.com/console (25 USD once, ID check).
2. **Create app** → name "MyBook", app, free.
3. Run **Actions → Release to Google Play** once and download the `mybook-aab-<n>` artifact.
4. Play Console → **Testing → Internal testing → Create release** → upload the `.aab` by hand (Google's API cannot do the first upload).
5. Fill **App content**:
   - Privacy policy: the URL above
   - Ads: No · App access: no login needed · Target audience: 18+
   - Data safety: no data collected, no data shared (all data stays on the phone)
   - Content rating questionnaire (category Utility)
6. **Store listing**: copy the texts from `play/listing/en-US/`, upload icon 512×512 PNG, feature graphic 1024×500 and 2–8 phone screenshots.
7. New personal accounts: run a **closed test with at least 12 testers for 14 days** before you can apply for production.

### Automatic upload (after the first manual upload)
1. Google Cloud console → create a service account → **Keys → Add key → JSON**.
2. Play Console → **Users and permissions → Invite** the service-account email → app permission "Release to testing tracks" (and "Release to production" if wanted).
3. GitHub secret `PLAY_SERVICE_ACCOUNT_JSON` = content of the JSON file.
4. Run the workflow: `internal` + `draft` to check in Play Console, later `production`.

Version code = build time in UTC (`yyDDDHHmm`), so every APK and Play build is higher than the one before.

---

## Web app (Firebase) – `web/`

Browser version with logins and shared books. Data is stored in **Cloud Firestore**, one document per book with its own `categories`, `entries` and `reminders`. Books are fully separate.
The Android app still keeps its own data on the phone (syncing it with the web app is a later step).

### Login
| Login with | Example | Notes |
|---|---|---|
| Email | `ravi@gmail.com` | "Send reset email" works |
| Mobile number | `9876543210` | 10 digits = +91. No SMS; password only |
| `admin2` | `admin2` | Master user |

Every new account (including `admin2`) must change its password at first login.

### Roles
| Action | Master (`admin2`) | Book admin | Book user |
|---|---|---|---|
| Create / rename / delete books | ✅ | – | – |
| Users page (all accounts, disable, force password change) | ✅ | – | – |
| Add members, create accounts, change roles | ✅ | ✅ (own books) | – |
| Categories, book settings | ✅ | ✅ | – |
| Add entries and reminders | ✅ | ✅ | ✅ |
| Edit / delete entries | all | all | own only |

The rules are enforced on the server in `web/firestore.rules`, not only in the UI.

### One-time Firebase setup
1. https://console.firebase.google.com → **Add project** (free Spark plan is enough).
2. **Authentication → Sign-in method → Email/Password → Enable**.
3. **Firestore Database → Create database** (production mode, region e.g. `asia-south1`).
4. **Authentication → Users → Add user**: `admin2@mybook.local` with your default password. Do this first, so nobody else can take the master login. On first login the app asks to change it.
5. **Hosting → Get started** (only to enable it).
6. **Project settings → Service accounts → Generate new private key**. In GitHub repo **Settings → Secrets and variables → Actions**:
   - Secret `FIREBASE_SERVICE_ACCOUNT` = content of the JSON file
   - Variable `FIREBASE_PROJECT_ID` = your project id
7. Push to `main` (or **Actions → Deploy web app → Run workflow**). The app is at `https://<project-id>.web.app`.

Deploy from a PC instead (bash):
```bash
cd web
npx firebase-tools login
npx firebase-tools deploy --only hosting,firestore:rules --project <project-id>
```

---

## Project structure

```
src/main/java/com/mybook/app/
  MyBookApp.kt              App + AppContainer (manual DI: prefs, repository, backupManager)
  MainActivity.kt           Edge-to-edge, light system bars
  data/
    Entities.kt             Book, Member, Category (EXPENSE/INCOME/REMINDER), Expense (type EXPENSE/SETTLEMENT/INCOME), Reminder
    Daos.kt, MyBookDatabase.kt   Room v5 (2→4, 3→4, 4→5 migrated; 4→5 adds remindDaysBefore/note + renewal types)
    ReminderNotifier.kt     Daily WorkManager job + phone notifications for reminders that need attention
    BookRepository.kt       All data operations (books, members, categories, entries, reminders, CSV)
    Prefs.kt                Active book, backup location (URI + name)/frequency/last time, device-only restore flag
    backup/BackupManager.kt Zip backup to a user-chosen document URI (SAF), restore from a picked file, WorkManager schedule, BackupWorker
  domain/
    Domain.kt               Money (INR, en-IN format, compact ₹3.2k/₹1.2L), DefaultCategories, Period, Balances, Reports, CsvExporter
  ui/
    MyBookRoot.kt           RestoreGate → Books list or per-book NavHost
    theme/Theme.kt          Light lavender (#F7F5FF), violet→pink gradient, white cards
    common/                 ScreenHeader, SquareIconButton, PeriodBar/Pills + PeriodPickerDialog, CategoryBadge, TransactionRow, CategoryDialog
    books/                  Book list + create/rename dialogs
    home/                   HomeScreen (menu, bell, tabs), DashboardTab (balance card, donut), CategoriesTab, IncomeTab, ReportsTab
    expenses/               EntryEditScreen (add/edit, optional split, inline category), CategoryEntriesScreen
    alerts/                 Reminders (payments + renewals / expiry)
    balances/               Balances & settle up
    admin/                  Admin (backup, categories, members)
    backup/                 BackupSection (Admin), RestoreGate (startup restore prompt)
```

### Navigation routes (per book)
`home` · `entry/{EXPENSE|INCOME}/{id|new}?category={id}` · `category/{id|all}` · `alerts` · `admin` · `balances`

---

## Limitations / ideas for next steps
- Notifications run once a day at the set hour (Android may delay them a little in battery saver).
- Bank SMS reading was tried and removed: Play Protect blocks sideloaded apps that request SMS permissions.
- No multi-phone live sharing (each phone has its own data; Drive backup is per Google account).
- Database migrations: 2→4, 3→4 and 4→5 are migrated; other schema changes reset data (POC).
- Split is equal shares only (no custom amounts or percentages yet).
