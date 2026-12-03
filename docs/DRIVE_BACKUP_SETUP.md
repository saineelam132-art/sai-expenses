# Drive backup: the one-time Google setup

**Read this before testing backup.** The code is finished, but Drive backup cannot work until a
Google OAuth client exists for this app. Without it, pressing "Sign in with Google" fails
immediately with `ApiException: 10` (`DEVELOPER_ERROR`) and nothing explains why — that error
means "Google has never heard of this app", not "something is broken in the code".

This is Google's requirement, not a choice in the app. It takes about ten minutes, once.

---

## What you are creating

One OAuth client ID, of type **Android**, tied to two things:

- the app's package name — `com.expensetracker.app`
- the SHA-1 fingerprint of the key your Android Studio signs debug builds with

Google uses that pair to recognise your app. If either changes, sign-in stops working until the
new one is registered.

---

## Step 1 — get your debug SHA-1

In Android Studio, open the Terminal tab at the bottom and run:

**Windows**

```
gradlew signingReport
```

**Mac / Linux**

```
./gradlew signingReport
```

Look for the block with `Variant: debug` and copy the line that starts with `SHA1:`. It looks
like:

```
SHA1: A1:B2:C3:D4:E5:F6:...
```

Copy the whole thing including the colons.

> If `signingReport` prints nothing useful, the debug key may not exist yet — build and run the
> app once first, then run it again.

---

## Step 2 — make a Google Cloud project

1. Go to <https://console.cloud.google.com/>
2. Sign in with **the same Google account you want your backups to go to**.
3. Click the project dropdown at the top, then **New Project**.
4. Name it anything (`sai-expenses` is fine). Create it, then make sure it is the selected
   project.

---

## Step 3 — turn on the Drive API

1. Go to <https://console.cloud.google.com/apis/library/drive.googleapis.com>
2. Press **Enable**.

Nothing works without this, and the error you get if you skip it is unhelpful.

---

## Step 4 — fill in the consent screen

1. Go to **APIs & Services → OAuth consent screen**.
2. Choose **External**, then Create.
3. App name: anything. Support email and developer email: your own address.
4. On the **Scopes** step, press **Add or remove scopes**, and add exactly this one:

   ```
   https://www.googleapis.com/auth/drive.appdata
   ```

   That scope grants access to a hidden folder that only this app can see. It does **not** grant
   access to your documents, photos or any other file in your Drive — Google enforces that, the
   app does not have to be trusted on it.
5. On the **Test users** step, press **Add users** and add your own Google address.

   This matters: while the app is unpublished, only accounts listed here can sign in. If you skip
   it, sign-in fails with "access blocked".

6. Save. **Leave the app in Testing — do not press "Publish app".** Publishing would start a
   Google verification review you do not need for an app only you use.

---

## Step 5 — create the Android OAuth client

1. Go to **APIs & Services → Credentials**.
2. **Create credentials → OAuth client ID**.
3. Application type: **Android**.
4. Package name: `com.expensetracker.app`
5. SHA-1 certificate fingerprint: paste the SHA-1 from step 1.
6. Create.

There is no file to download and nothing to paste back into the project. An Android OAuth client
is matched by package name and signature at sign-in time — this is why there is no
`google-services.json` in the repo and why you should not add one.

---

## Step 6 — test it

1. Build and run the app.
2. **Settings → Backup to Google Drive → Sign in with Google**, and pick the account you added as
   a test user.
3. Press **Back up now**.
4. Within a few seconds, **Last backed up** should change from `never` to `just now`.

If it stays on `never`, the **Last problem** line directly underneath says why. The usual causes,
in order of likelihood:

| What you see | What it means |
|---|---|
| `ApiException: 10` at sign-in | The SHA-1 or package name in step 5 does not match. Re-run `signingReport`. |
| "access blocked" at sign-in | Step 4's test user list is missing your address. |
| `Drive returned HTTP 403: insufficientPermissions` | Step 3 (enable the Drive API) was skipped. |
| `Drive returned HTTP 403: storageQuotaExceeded` | The Google account's Drive is full. |
| `no connection` | No network. It retries by itself; nothing to do. |

You can also watch it happen: filter logcat on the tag **`Backup`**.

---

## Confirming the backup is really there

The App Data folder is invisible in the Drive app and website by design — that is the point of it,
not a bug. Two ways to confirm:

- **Drive storage usage.** Go to <https://drive.google.com/settings/storage>. The figure goes up
  by the size of the backup, with nothing new appearing in your file list.
- **The app itself.** The "Last backed up" line only updates after Drive has accepted the upload,
  so a recent time there means Drive has it.

To see the folder listed, visit <https://myaccount.google.com/connections>, find this app, and it
will show that it has access to its own app data.

---

## Testing that restore actually works

This is the part worth doing properly — a backup you have never restored is a guess.

1. Make a few transactions so there is something to lose.
2. Wait for **Last backed up** to show a recent time.
3. **Android Settings → Apps → Expense Tracker → Storage → Clear storage.** (Or uninstall and
   reinstall — same effect, and closer to a new phone.)
4. Open the app. Grant the permissions. Go to **Settings → Cash, loans, assets & friends setup**.
5. At the top of that screen is **"Coming from another phone?"**. Sign in with the same Google
   account.
6. It should find the backup and offer **Restore from backup**. Press it.
7. The app closes itself — this is deliberate, not a crash. Android keeps the database file open
   and cached, so the restored file only takes effect in a fresh process.
8. Open it again. The ledger, accounts, loans, friends and settings should all be back.

**Do step 5 before filling in any balances.** Setup's first question is how much cash you have,
and answering it starts a second set of books that then has to be reconciled with the restored
one. The restore card is deliberately placed above those fields for this reason.

---

## What is in a backup, and what is not

**In:** every transaction, all accounts and balances, loans and their installment schedules,
the credit line, friends and what they owe, custom categories, keyword rules and budgets.

**Also in:** the original SMS and notification text, exactly as received. This is deliberate —
that text is the only complete record of what the bank actually said, it is the sole source for
money coming *in*, and it is what lets a transaction be re-checked or re-parsed later. A backup
without it would restore a ledger that cannot be audited against its own evidence. The protection
is where it goes, not what is left out: a hidden folder in your own Drive that only this app can
read.

**Not in:** your Google password, and any bank or UPI credential. The app has never held one.

---

## One limitation to know about

A backup can only be restored by an app build with the **same database schema version**. The
restore screen checks this and refuses a mismatch rather than installing it, because the app is
configured to wipe a database whose version it does not recognise — so installing a mismatched
backup would destroy the data it was asked to recover.

Practically: if a future update changes the schema, restore a backup made before that update by
installing the older build first. The refusal message tells you both version numbers. Your backup
is never modified or deleted by a failed restore attempt.
