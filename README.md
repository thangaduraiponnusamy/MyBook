# MyBook – shared expense tracker (Android + web)

Kotlin + Jetpack Compose app for tracking household, flatmate and trip expenses in **₹ INR**.
The Android app and the web app use the **same Firebase database** (free Spark plan): same logins, books and entries.
The phone keeps an offline copy; changes sync when it is online again.

- Package: `com.mybook.app` · minSdk 26 · targetSdk 35
- Repo: https://github.com/thangaduraiponnusamy/app (APK built by GitHub Actions)

---

## Features

### Login, books & people
- **Sign in** with email, mobile number or `admin2` (same accounts as the web app, see [Login](#login) and [Roles](#roles)).
- **Books** = separate ledgers (e.g. Home, Flatmates, Goa trip). Only the master (`admin2`) creates, renames and deletes books.
- **People** = names used to split costs (e.g. "Durai, Thanga"); they need no login.
- **Logins with access**: book admins add logins (Admin page) as Admin or User.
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
- Optional receipt photo (expenses only). The photo stays on the phone that added it (file storage is not free on Firebase).
- Book users edit and delete only their own entries; admins all entries.

### Reminders (bell icon)
| Type | Examples | Button |
|---|---|---|
| **Payment** | Rent, EMI, school fees, bills | **Mark paid** = records an expense, moves to next due date |
| **Renewal / expiry** | ATM / debit card, credit card, driving licence, passport, vehicle insurance, PUC, service, health / life insurance, FD maturity, warranty, subscription, gas cylinder, medicine, birthday, anniversary | **Renewed** = set the new expiry date |

- Each reminder: type, name, amount (optional for renewals), due / expiry date, repeat (Once / Weekly / Monthly / Yearly), **remind me N days before**, note.
- Shows under **Needs attention** (and on the bell badge + Home banner) from N days before the date.
- **Phone notification** once a day for every reminder that needs attention (Android 13+ asks for permission when you open Reminders).
- Renewal types are editable in Admin ("Renewal / expiry types"). Note field: never store card numbers, PIN or CVV.

### Admin page (☰ menu → Admin, book admins only)
- **Logins with access**: add a login (creates the account with a temporary password if needed), switch Admin / User, remove.
- **Reminders**: default "remind days before" for new reminders (7, saved for the book) and daily notification hour (9, this phone).
- Add / edit / delete **expense, income and renewal / expiry categories** (name, emoji, colour). Used categories can't be deleted.
- Add / remove **people for splitting costs** (people with entries can't be removed).

### Balances & settle up (☰ menu)
- Who owes whom across all split expenses, with suggested payments and "Mark paid" settlements.

### Export
- ☰ menu → **Export to CSV (Excel)**: all entries, UTF-8 with BOM, spreadsheet-formula injection neutralised.

---

## Old phone data (before Firebase)

Earlier versions kept data only on the phone, with a Google Drive backup file. The Drive backup is gone: Firebase now keeps the data.

- Sign in as `admin2`. The book list shows an **Old phone data** card → **Upload to cloud**. Running it twice does not create duplicates.
- Old backup on Drive: same card → **Open old backup file** → pick `MyBook-backup.zip` → then **Upload to cloud**.
- A book whose name already exists in the cloud is uploaded as "<name> (phone)".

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

## Web app (Firebase) – `web/`

Browser version with logins and shared books. Data is stored in **Cloud Firestore**, one document per book with its own `categories`, `entries` and `reminders`. Books are fully separate.
The Android app uses the same database and the same logins.

### Login
| Login with | Example | Notes |
|---|---|---|
| Email | `thanga@gmail.com` | "Send reset email" works |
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
8. **Android app**: Project settings → **Add app → Android**, package `com.mybook.app` (skip the `google-services.json` download). Then add these GitHub **variables** (not secrets; the values are not secret, the rules protect the data):

   | Variable | Where to find it |
   |---|---|
   | `FIREBASE_PROJECT_ID` | Project settings → Project ID (already set in step 6) |
   | `FIREBASE_API_KEY` | Project settings → Web API key |
   | `FIREBASE_APP_ID` | Project settings → Your apps → Android app → App ID (`1:...:android:...`) |

   The next APK build connects to Firebase. Without them the app shows "Firebase is not set up".

All of this is free (Spark plan). Not used because they need the paid Blaze plan: file storage (receipt photos) and SMS login.

---

## Tests

All tests use the free local **Firebase emulators** (project `demo-mybook`), never the real database. GitHub Actions runs them on every push (`.github/workflows/test.yml`):

| Test | What it checks |
|---|---|
| `web/test/rules.test.mjs` | Firestore rules: master / admin / user / outsider, disabled users, entry and reminder checks |
| `web/test/web.test.mjs` | Web app in Chrome: login, forced password change, book, people, new login, entries, user rights |
| `src/test/.../CloudModelTest.kt` | Login names, Firestore field mapping, balances |
| `src/androidTest/.../CloudFlowTest.kt` | Android app on an emulator against Firebase: master and user flow, rules, wrong password |

Run the web tests on a PC (bash, needs Node 22 and Java 21):
```bash
cd web
npm install
npx playwright install chromium
npm test
```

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
  MyBookApp.kt              App + AppContainer (manual DI: cloud, auth, repository, uploader)
  MainActivity.kt           Edge-to-edge, light system bars, shows sync errors
  data/
    CloudAuth.kt            Firebase connection (config from BuildConfig), sign-in, password change, new accounts
    CloudModel.kt           Login names, roles, Firestore document <-> app model
    BookRepository.kt       All data operations on Firestore (books, logins, people, categories, entries, reminders, CSV)
    Entities.kt             Book, Member (person), Category, Expense (EXPENSE/SETTLEMENT/INCOME), Reminder
    Daos.kt, MyBookDatabase.kt   Old on-phone Room database (v6), only read for the upload
    LocalUploader.kt        One-time upload of old phone data (master)
    ReminderNotifier.kt     Daily WorkManager job + phone notifications for reminders that need attention
    Prefs.kt                Active book, notification hour, uploaded books (this phone)
    backup/BackupManager.kt Opens an old backup zip so it can be uploaded
  domain/
    Domain.kt               Money (INR, en-IN format, compact ₹3.2k/₹1.2L), DefaultCategories, Period, Balances, Reports, CsvExporter
  ui/
    MyBookRoot.kt           AuthGate (login / forced password change) → Books list or per-book NavHost
    auth/                   Login and change password screens
    theme/Theme.kt          Light lavender (#F7F5FF), violet→pink gradient, white cards
    common/                 ScreenHeader, SquareIconButton, PeriodBar/Pills + PeriodPickerDialog, CategoryBadge, TransactionRow, CategoryDialog
    books/                  Book list, account menu, create/rename dialogs, old phone data upload
    home/                   HomeScreen (menu, bell, tabs), DashboardTab (balance card, donut), CategoriesTab, IncomeTab, ReportsTab
    expenses/               EntryEditScreen (add/edit, optional split, inline category), CategoryEntriesScreen
    alerts/                 Reminders (payments + renewals / expiry)
    balances/               Balances & settle up
    admin/                  Admin (logins, reminders, people, categories)
```

### Navigation routes (per book)
`home` · `entry/{EXPENSE|INCOME}/{id|new}?category={id}` · `category/{id|all}` · `alerts` · `admin` · `balances`

---

## Limitations / ideas for next steps
- Notifications run once a day at the set hour (Android may delay them a little in battery saver).
- Bank SMS reading was tried and removed: Play Protect blocks sideloaded apps that request SMS permissions.
- Receipt photos are not shared (stay on the phone that added them).
- Google Play publishing is on hold (one-time 25 USD fee); the APK is installed from GitHub Releases.
- Split is equal shares only (no custom amounts or percentages yet).
