# MySms v1.0.107 — Steadier Release Checks (Zero Internet Permission)

**Package ID:** `com.traisms.app`  
**Minimum Android Version:** Android 7.0 (API 24) • **Target SDK:** Android 16 (API 36)  
**Network Permissions:** **0 (`INTERNET` & `ACCESS_NETWORK_STATE` stripped at Manifest merge)**

---

## Download & Install

Download **`MySms-v1.0.107-release.apk`** from the [**MySms Latest Release Page**](https://ddastoor.github.io/TRAISms/) or the **Assets** section below:

1. Verify the file's SHA-256 checksum against `SHA256SUMS.txt`:
   ```bash
   sha256sum -c SHA256SUMS.txt
   ```
2. Transfer `MySms-v1.0.107-release.apk` to your Android phone and open it to install.
3. Launch **MySms** and tap **Set MySms as Default SMS App** to import and encrypt your existing SMS/MMS inbox on-device *(existing TRAISms `v1.0.11+` installs upgrade smoothly in-place with zero data loss)*.

### Release Signing Certificate & Upgrading from `<= v1.0.10`

- **Permanent Release Signing Certificate SHA-256:**
  - `d28e0087a0a1b08f1e5e4ce9eb39f6b8894468c5ba21cb8bdadc1aa02b6484e6`
  - `D2:8E:00:87:A0:A1:B0:8F:1E:5E:4C:E9:EB:39:F6:B8:89:44:68:C5:BA:21:CB:8B:DA:DC:1A:A0:2B:64:84:E6`
- **Why earlier builds (`<= v1.0.10`) showed `"App not installed"` / `"Something went wrong"`:** Earlier CI runs lacked persistent signing secrets and generated an ephemeral signing certificate on every build (`v1.0.9`: `a3ddbe39...`, `v1.0.10`: `e8bf038b...`), triggering Android `INSTALL_FAILED_UPDATE_INCOMPATIBLE` rejections on update. Separately, `-debug.apk` and `-release.apk` use different signing certificates and cannot be installed over one another.
- **One-Time Migration (only if upgrading off an older `<= v1.0.10` build):**
  1. Open MySms (or TRAISms) → **Backup & Restore** and export an encrypted `.trai` backup (remembering your passphrase).
  2. Uninstall the old ephemeral-signed `<= v1.0.10` build once.
  3. Install the permanent-signed `MySms-v<version>-release.apk` (verify the cert SHA-256 above if desired).
  4. Set MySms as Default SMS App (following Android 15/16 Restricted Settings instructions below if prompted) and import your `.trai` backup under **Backup & Restore**.
  5. All `MySms-v*-release.apk` (and prior `TRAISms-v*-release.apk` `>= v1.0.11`) releases share the permanent signing certificate and internal package ID (`com.traisms.app`) and upgrade directly in-place without uninstalling or losing data.

### Installing on Android 15 / 16 (Google Pixel & Sideloaded APKs)

On Android 15 and 16 (including Google Pixel devices), Android's **Enhanced Confirmation Mode** restricts APKs sideloaded outside the Play Store from becoming the Default SMS App, displaying *"App was denied access to be default SMS app ... restricted permissions"*. This is an OS sideloading safeguard — MySms meets all Android 14–16 `ROLE_SMS` requirements while maintaining zero network permissions.

**If installing shows _"Google Play Protect — App blocked to protect your device"_ (Enhanced Fraud Protection, e.g. on Pixels in India):** Play Protect blocks *every* sideloaded app that requests SMS permissions when it is installed from a browser, chat app or file manager, and the dialog has no install option. Either:

- **Pause Play Protect scanning just for the install:** Play Store → profile icon → **Play Protect** → ⚙️ → turn off **Scan apps with Play Protect**, install the APK, then turn scanning back on; or
- **Install from a computer over USB:** `adb install MySms-v<version>-release.apk` (ADB installs are not blocked).

**If it shows _"Harmful app blocked"_ instead:** Play Protect's scanner has judged this particular APK potentially harmful. Apps that read and send SMS look like SMS-stealing malware to it, even with no internet access. Tap **More details** first (some phones offer **Install anyway**), or install over USB as above. Make an encrypted backup (**Backup & Restore**) before relying on a sideloaded build, because Play Protect may later offer to remove it. The app's owner can ask Google to re-check a wrong verdict with the [Play Protect appeal form](https://support.google.com/googleplay/android-developer/contact/protectappeals), using the APK's SHA-256 from `SHA256SUMS.txt`.

To unlock Default SMS access in 3 steps:

1. **Open MySms App info** — Tap **Open App Info** inside MySms (or go to **Settings → Apps → MySms**).
2. **Allow restricted settings** — Tap the **⋮** (top-right) menu → **Allow restricted settings**, then verify with your PIN, pattern, or fingerprint.
3. **Set MySms as Default SMS App** — Return to **MySms** and tap **Set MySms as Default SMS App** (or choose **MySms** under **Settings → Apps → Default apps → SMS app**).

> **Tip:** On Android 13–16, the **⋮ → Allow restricted settings** menu item in App info often appears **only after** you first tap **Set MySms as Default SMS App** once and dismiss Android's blocked dialog.

---

## What's New in v1.0.107 (versionCode 108)

Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions** and no new permissions. The app works exactly as in v1.0.106.

- **Steadier release checks:** an automated layout test for the New Message screen failed now and then on a busy build machine, which could block a release. It now waits for the contact list properly. The full test suite then passed in all of its last 6 runs.

---

## What's New in v1.0.106 (versionCode 107)

Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions** and no new permissions. This release removes the last two money features.

- **Removed: Expense pack & split.** When you select messages in a conversation, the bar no longer has the split button. **Copy**, **Forward**, **Star**, **Mark unread** and **Delete** stay.
- **Removed: the "Pay via UPI" chip.** MySms no longer opens a UPI app to pay from a message.
  - **Show as QR** no longer turns a UPI ID into a payment code; it shows a phone number or the message text.
  - **Copy UPI ID** stays, along with the other chips: Join Meet, Copy OTP, copy reference numbers, and the calendar chips for flights, trains, deliveries, shows, appointments and hotels.
- Nothing is deleted on update: neither feature saved anything of its own.

---

## What's New in v1.0.105 (versionCode 106)

Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions** and no new permissions. This release removes what was left of Money & Bills.

- **Removed: the Money tab** in a conversation's info (**⋮ → Thread info & media**). It now has **Media**, **Links** and **OTPs**.
- **Removed: the "Remind Bill Due" chip** on bill messages, in the inbox and in conversations.
  - The other chips stay: **Pay via UPI**, **Copy UPI ID**, **Join Meet**, **Copy OTP**, and the calendar chips for flights, trains, deliveries, shows, appointments and hotels.
  - Calendar events you already added with the old chip stay in your calendar app.
- **Still here:** **Expense pack & split** on selected messages, and **Birthday Wishes**.
- Nothing is deleted on update: neither the tab nor the chip saved anything of their own.

---

## What's New in v1.0.104 (versionCode 105)

Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions** and no new permissions. This release removes three features.

- **Removed: Money & Bills.** The Money & Bills screen (Overview, Bills, Subs and Refunds tabs) is gone, along with:
  - the spend strip on the Transactions tab, and the "today" line on the home-screen widget;
  - budgets and budget alerts, "Was this you?" debit checks, and the "Not a bill" button;
  - money statement exports, the Money & Bills fingerprint lock, and its home-screen shortcut.
- **Removed: Trips & Parcels.** The Trips & Parcels screen, the trips strip on the Service tab, and the delivery-day and travel-day cards are gone.
- **Removed: Automation & Digest.** Inbox rules and the daily digest notification are gone. So is the **Auto-trash** button for noisy senders; **Block** and **Mute** stay.
- **Updating keeps your messages and everything else.** Messages, reminders, notes, stars, pins, locks, blocked senders, nicknames and other settings are kept.
  - On first launch, MySms deletes the data only these features used: bills marked paid, parcels marked delivered, inbox rules, budgets and the digest time.
  - It also cancels their leftover background jobs and removes their notification channels.
  - Older `.trai` backups still restore. The parts for the removed features are skipped.
- **These stay:**
  - a conversation's **Money** tab (amounts in that chat);
  - **Expense pack & split** on selected messages;
  - the **Pay** and bill-due reminder chips on messages;
  - **Birthday Wishes** (Settings now shows it in its own group).

---

## What's New in v1.0.103 (versionCode 104)

Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions** and no new permissions. Everything below runs on the phone.

- **A retrained on-device model for money messages:** MySms's built-in classifier (a small neural network run by Google's LiteRT, formerly TensorFlow Lite) was trained on 76 hand-written examples and knew 6 kinds of message. It now knows 11, including bill due, payment done, money received, investment done (SIP processed, units allotted), mandate set up and promotion. It was retrained on about 6,700 examples covering the big banks, card issuers, fund houses, and phone, power, gas and insurance billers. The new model file is 117 KB.
  - On messages written separately and never used for training, it is right **92%** of the time.
  - No real bill among them comes close to being mistaken for a receipt.
- **Receipts the rules mistook for bills now stay off the Bills tab:** Money & Bills still finds bills, amounts and due dates with its exact rules. When the model is very sure a "bill" is really a receipt, a credit, an investment, a mandate set-up or an ad (for example a cashback on your electricity bill payment, or a shop's e-bill), it leaves the Bills tab. The model never overrules "will be debited" reminders, or a bill you marked paid or unpaid yourself.
- **Reminders the rules missed now show as bills:** the model also catches bill reminders worded in ways the rules don't recognise, such as "NACH presentation … is scheduled" or "maintenance … is pending, pay by the 10th".
- **New "Not a bill" button on every bill card:** one tap removes the card, with Undo. MySms remembers the sender and the wording, with amounts and dates ignored, so next month's look-alike message never shows up either. Other bills from the same sender still show. "Not bills (n)" at the bottom of the Bills tab lists your choices and lets you bring any back.
  - Your choices are kept in the encrypted settings and included in your `.trai` backups.
  - The daily digest and home-screen widget bill counts follow them.

---

## What's New in v1.0.102 (versionCode 103)

Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions** and no new permissions.

- **SIP receipts are no longer "Upcoming" bills:** a mutual fund message saying your SIP installment "is processed @NAV ... units are allotted" reports money already invested, but Money & Bills listed it on the Bills tab as an upcoming bill notice. Processed installments and fund allotments now stay off the Bills tab; SIP reminders that money *will* be taken ("will be debited on …", "due on …") still show there.
- **SIPs are named after their fund:** on the Subs tab the same SIP showed as "Rs. 4999.75 is processed @NAV of Rs. 159". It's now "quant Multi Asset Allocation Fund" (or whichever fund), and each month's installment groups into one monthly SIP. Amounts are never taken as merchant or biller names any more.

---

## What's New in v1.0.101 (versionCode 102)

Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions** and no new permissions. A hardening release for rare failures, each tested on an Android 17 phone (emulator).

- **A lost encryption key no longer crashes MySms:** if Android's secure key storage ever loses or damages the key that unlocks MySms' encrypted copy of your messages (rare: a system update or a storage problem), MySms used to crash every time you opened it. It now shows a recovery screen instead. **Try again** reopens MySms if the key comes back. **Start fresh** (after confirming, and with your screen lock if the phone has one) deletes only the copy that can't be unlocked and rebuilds MySms from your phone's own SMS storage, so your texts come back; stars, notes, reminders and rules come back from a .trai backup. Photos and other attachment files are never deleted.
- **Damaged storage doesn't stop MySms opening:** if Android's background-task storage can't be opened (storage full or damaged), MySms used to crash at every launch. Now it opens normally and only background jobs (cleanups, the daily digest, scheduled backups) pause until the storage works again.
- **The Backup screen says what a backup holds:** every text (including the words in picture messages), stars, pins, reminders, rules, nicknames, locked and blocked lists, and settings. Photos, videos, voice notes and other attachments aren't included; tap Save on one to keep a copy.

---

## What's New in v1.0.100 (versionCode 101)

Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions** and no new permissions. A layout and polish release, checked on an Android 17 Pixel 7 at 1.3x text and on every screen and dialog up to Android's largest (2x) text.

- **Dialogs never run off the screen any more:** on Android 15 and later, Feedback & GitHub and 17 other dialogs (Send To, Snooze, Reminders, Export, Rule editor, Jump to date, Conversation info and more) could be taller than the screen at large text sizes, with their buttons cut off under the gesture bar. Every dialog now fits between the status bar and the navigation bar (and above the keyboard), keeps its buttons on screen, and scrolls its contents.
- **Every dialog scrolls:** the dozen dialogs whose text couldn't scroll (fraud report, OTP warning, delete-for-good confirmations, PIN entry, QR code, budgets, time pickers…) now do, so nothing is cut off at large text.
- **No more cut-off labels:** bottom-tab labels ("Messa…"), tab labels ("Trips & Tickets…"), and screen titles ("Blocked & Spam (190…") now shrink slightly to fit instead of being cut, all five bottom tabs at the same size.
- **Tidier rows at large text:** sender names in Snoozed and Blocked & Spam no longer get squeezed to a few letters by buttons and badges; snooze times and message counts wrap neatly; a message's Remind and Delete buttons stay together instead of Delete sitting alone on a line; the compose screen shows "38 chars • 1 SMS" instead of "38 chars…".
- **Same look as before at normal text sizes:** dialogs are full width with even margins (at most 560dp wide on tablets).

---

## What's New in v1.0.99 (versionCode 100)

Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions** and no new permissions.

- **Installs again:** v1.0.98 was the first build made with Android's code optimizer (R8), and it wouldn't install on at least one phone. This release is built the way v1.0.97 and earlier were, so it installs as an update as before. It keeps v1.0.98's settings safeguard (MySms never resets settings it can't read; it stays locked instead).

---

## What's New in v1.0.98 (versionCode 99)

Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions** and no new permissions.

- **Optimized build:** the APK is now built with Android's code optimizer (R8), which makes the screen libraries MySms uses (Jetpack Compose and friends) faster: smoother scrolling, quicker start-up, and an APK about 11 MB smaller (about 42 MB instead of 53 MB). MySms' own code is kept exactly as written, so this changes how fast it runs, not what it does. If anything looks off after updating, please tell me and I'll fix it right away.
- **Settings are never reset by a version mismatch:** if a version of MySms can't read your (intact, encrypted) settings, it now stays locked and leaves them untouched instead of starting over with defaults.

---

## What's New in v1.0.97 (versionCode 98)

Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions** and no new permissions. A smoothness release.

- **Less work in the background of every screen:** the Money, Subscriptions, Refunds, Trips and digest analyses (which read every message) used to re-run on every new message, mark-as-read and sync batch, even while you were just reading your inbox. Now each runs only while its screen is open. The first time you open Money or Trips you may see a spinner for a moment.
- **Returning to MySms is lighter:** each time you came back, MySms read the text of every message in your phone's SMS store just to find the new ones. It now checks the message list first and reads only what's new.
- **Chats open faster:** a chat opens straight at the newest message instead of scrolling through the whole conversation, and the open/close fade is quicker.
- **Typing in search keeps up:** the inbox search box no longer drops letters or jumps the cursor when you type fast.
- **Lighter inbox rows:** times and sender initials are formatted without rebuilding the same helpers for every row.

---

## What's New in v1.0.96 (versionCode 97)

Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions** and no new permissions.

- **An incoming picture message is never lost:** Android gives MySms about 10 seconds to handle each incoming message. If MySms was busy (for example restoring a backup), an incoming MMS could be dropped for good, and a text could be saved without a notification. MySms now finishes the job in the background instead, and a message that's already saved is never saved twice.
- **Texts are kept even if MySms can't open its database:** in the rare case MySms' encrypted database can't be opened when a text arrives, the text is still saved in your phone's own SMS store, and MySms picks it up later.
- **Notification replies give feedback when MySms is busy:** if a reply from a notification can't finish in time, the notification is cleared and MySms says *"Reply may not have been sent, open MySms to check"* instead of spinning forever (where a second reply could have sent it twice).
- **No duplicate picture messages when MySms isn't your default SMS app:** your default app downloads the MMS and MySms imports its copy, instead of saving and downloading a second one.
- **Restoring a backup never duplicates texts in your phone's SMS store:** a restore that was interrupted and run again (or a restore onto a phone that already has those texts) reuses the existing ones.
- **Smoother inbox and chats:** the scam check and smart chips for each conversation and message are now worked out in the background and remembered, instead of being recalculated on screen every time a row scrolls into view or a new message arrives.

---

## What's New in v1.0.95 (versionCode 96)

Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions** and no new permissions. This release comes from four independent reviews of the whole app, focused on never losing your data.

- **Settings can't be wiped by a hiccup:** if Android's key store is briefly unavailable when MySms starts (it happens on some phones right after a reboot), MySms used to fall back to default settings and save them, which could switch App Lock off and erase your lock PIN, private notes and budgets. Now it waits for the key, keeps MySms locked in the meantime, and never overwrites your real settings. A truly damaged settings file is kept aside before starting fresh.
- **Auto-delete asks first:** choosing a period for personal, bank, service or all messages now shows what will be permanently deleted and asks you to confirm. Promotions and OTPs still apply with one tap. Auto-delete also never touches pinned chats or messages with a reminder (as well as starred, archived and locked ones).
- **Restoring a backup is gentler:** it adds the backup's private notes and budgets to the ones on your phone instead of replacing them, and it never switches auto-delete back on (which could otherwise delete the very messages you just restored).
- **Backups are really verified:** each new backup is decrypted and checked before it replaces the old one, and read back after saving. A full disk or a storage error is reported as a failure instead of "Success".
- **Your clipboard is safe:** the OTP auto-clear no longer wipes something you copied in another app afterwards.
- **Home-screen widget locked down:** other apps can no longer trigger the widget's actions.
- **MMS sends aren't marked failed too early:** MySms now waits up to 5 minutes for the carrier (it waited 45 seconds, so slow networks showed "Failed" and a Retry sent the picture twice).
- **Daily digest is steadier:** small network clock corrections no longer push it to the next day, and it reads only recent messages, so it works on phones with huge inboxes.
- **Smoother with big inboxes:** sorting, filtering and searching conversations now happens off the screen's thread, and the locked-chats list no longer re-reads every message when nothing is locked.

---

## What's New in v1.0.94 (versionCode 95)

Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions** and no new permissions. Fixes from a second review of the last few releases.

- **Unblocking works for numbers blocked in v1.0.89–v1.0.90:** "Block calls too" also puts a number on your phone's own block list. Since v1.0.91, unblocking in MySms only lifts the blocks MySms added, but it wasn't tracking blocks made before that change, so unblocking someone blocked back then left them blocked on the phone (no calls, no texts). MySms now picks those up once, on first launch.
- **Locked chats leave the share sheet after updating:** people whose chat is locked or hidden (or everyone, while App Lock is on) are now removed from Android's share sheet every time MySms starts, including ones added by an older version.
- **A share never overrides what you tapped next:** if you share a large video to MySms and tap a message notification while it's still copying, MySms now opens the message you tapped instead of jumping to the composer afterwards.
- **"Sharing an OTP?" keeps your text:** if the screen rotates or the theme changes while that warning is open, your message is put back in the box instead of disappearing. And if you leave a chat while MySms is still checking a message for a code you just received, it finishes the check first and doesn't send if it finds one.
- **Gas cylinder:** "Cylinder will be delivered on or before 15-Dec" now counts as a booking, not a delivery.
- **Complaints & tickets:** "Your ticket no … has been closed" now marks the ticket resolved, a service request mentioning a screen repair is no longer mistaken for a movie ticket, and "complaint ticket no 123…" is recognised.

---

## What's New in v1.0.93 (versionCode 94)

Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions** and no new permissions.

- **Sharing a photo to MySms always opens the composer:** sharing a photo or file from another app (Gallery, Files, a browser) could occasionally open the inbox instead of a new message with the photo attached. It happened when a small file was copied very quickly. Fixed.
- **Undo Send shows what's going:** the bar now reads, for example, *Sending "Running 10 min late"* instead of just "Sending…", so you know which message you'd be undoing.
- **No duplicate reply chips:** a suggested reply that's already one of your quick-reply templates (like "On my way") is no longer shown twice above the message box.

---

## What's New in v1.0.92 (versionCode 93)

Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions** and no new permissions. Polish for the Money tab's newer cards.

- **Large text looks right:** with a bigger font size, the Renewals & Returns rows put their Open and Remind buttons under the title instead of squeezing it to a few letters. The gas cylinder and complaint buttons wrap to a new line instead of disappearing or getting cut off.
- **Clearer names:** a renewal from a business MySms doesn't have a name for shows its short code (for example "HDFCLI") instead of the full header, and "FASTag • FASTAG" is just "FASTag".
- **Budget warning colour:** a budget past 80% now shows in amber (it was green, which looked like "all good"); over budget stays red.

---

## What's New in v1.0.91 (versionCode 92)

Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions** and no new permissions. These are fixes to the features added in the last few releases.

- **Undo Send never loses a message:** if you send a second message during the 5-second Undo window, the first one goes out at once instead of being dropped. Messages always go out in the order you sent them.
- **"Call bank" only uses your real bank's number:** on "Was this you?", the call button now only takes a helpline from your bank's registered sender (for example `VM-HDFCBK-T`), never from a message sent by an ordinary mobile number or one flagged as a possible scam.
- **No QR codes for scams:** "Show as QR" on a message flagged as a possible scam shows only the text, never a scannable payment link or number.
- **Fewer false "fake bank" warnings:** a friend writing "send it to my bank account" is no longer flagged. The warning now needs a named bank, a threat or reward, and a link or a number to call.
- **Bank alerts notify first:** the monthly budget check now runs after the bank SMS notification is shown, so it can never delay it. Budget alerts also skip the transactions you excluded on the Money screen, matching the budget card.
- **Unblocking is careful:** unblocking someone in MySms only removes them from the phone's own block list if MySms put them there. Numbers you blocked in the Phone app stay blocked.
- **Private chats stay out of the share sheet:** locked and hidden chats are never offered as direct-share targets, nor is anyone while App Lock is on. Turning on App Lock or locking a chat removes them.
- **Camera photos survive:** a photo taken from the chat's camera button is kept even if Android closes MySms while the camera is open.
- **Tickets aren't complaints:** bus, train, flight and movie tickets no longer appear in Complaints & Tickets.
- **Gas cylinder status is accurate:** a booking SMS that says "will be delivered" or "cash memo generated" is no longer shown as delivered.

---

## What's New in v1.0.90 (versionCode 91)

Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions** and no new permissions.

- **Android Auto:** messages from people now show up in Android Auto. It can read them aloud, and you can reply by voice or mark them as read, without touching your phone. (Turn on MySms in the Android Auto app's notification settings if it doesn't appear.)
- **Wear OS watches:** the same messages show as a conversation on your watch, with reply and mark-as-read.
- **On the phone:** these notifications now use Android's conversation style, still one notification per message and never merged. OTPs, bank alerts and other business messages look the same as before.

---

## What's New in v1.0.89 (versionCode 90)

Seven more connections to the rest of your phone. Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions**, no new permissions, and nothing is sent without your tap.

- **Report fraud:** suspicious messages (the red Scam Shield banner) and chats from unknown senders now have **Report fraud**. **Copy & open Chakshu** copies the sender, time and text, and opens the government's Chakshu page on Sanchar Saathi (sancharsaathi.gov.in/sfc) in your browser so you can paste them in. If you've already lost money, **Call 1930** dials the national cyber-fraud helpline.
- **Block calls too:** blocking a phone number in MySms now also puts it on your phone's own block list, so that number can't call you either. Unblocking in MySms removes it from both. Business senders are never added. **Blocked & Spam** has a button that opens your phone's call block list. Turn it off in **Settings → Muted Senders & TRAI 1909 DND**.
- **Alarms and timers from messages:** train, flight and show bookings get **Set alarm 1 h before**. Messages like *"arriving in 25 mins"* get **Set 25-min timer**. Both open your Clock app, and OTP messages never get a timer.
- **Add to home screen:** **⋮ → Add to home screen** pins a chat to your home screen, so it opens in one tap.
- **Add to existing contact:** unknown numbers now also offer **Add to existing contact**, alongside **Add to Contacts**.
- **Print:** a conversation's **Export** dialog has **Print**, which sends it to any printer app or **Save as PDF**.
- **Show as QR code:** long-press a message → **Show as QR code**. It shows the message's UPI payment link (scan with any UPI app), else its phone number, else the text, as a QR code made on your phone.

---

## What's New in v1.0.88 (versionCode 89)

Works better with your other apps. Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions**, no new permissions, and nothing is sent without your tap.

- **Direct share:** people you text now appear at the top of Android's share sheet. Share a photo or link to one, and MySms opens a message to that person with it attached, ready for you to send.
- **Camera and voice notes:** the **+** attachment sheet has **Camera** (take a photo with your camera app) and **Voice note** (record with your voice recorder app). Both are attached to an MMS without MySms asking for camera or microphone permission.
- **Search image:** in the full-screen view of a photo someone sent you, **Search image** opens it in Google Lens. On phones without Lens it offers any app that can search an image, such as Bixby Vision.
- **Birthday wishes:** on the morning of a saved contact's birthday (from your Contacts), a notification offers **Wish Asha**. It opens MySms with *"Happy birthday Asha! Wishing you a wonderful year ahead."* ready to edit and send. Nothing is sent automatically. Turn it off in **Settings → Delivery, Travel & Birthday Cards**.
- **Running late:** in person chats, a **Running late…** chip next to the reply suggestions fills in *"Running about 10 minutes late, sorry!"* (5, 10, 15 or 30 minutes).

---

## What's New in v1.0.87 (versionCode 88)

Money, safety and everyday tools. Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions**, no new permissions, and nothing is sent without your tap.

- **Monthly budgets:** **Money & Bills → Overview → Monthly budgets → Set budgets** sets a limit for **food delivery**, **shopping** and **fuel**. Progress bars fill from the debit SMS your bank sends. When a debit pushes a category to 80% and then 100%, you get one notification each that month.
- **"Was this you?":** recent debits that look unusual against your own history get flagged in the transaction list:
  - What counts: a large payment (₹2,000 or more, and 3 times your usual), or a first payment of ₹1,000 or more to a merchant you haven't paid in 6 months.
  - **Call bank** dials the helpline number taken from that bank's own SMS; **It was me** clears the flag.
  - It needs at least 10 earlier payments, so a new install doesn't flag everything.
- **Complaints & tickets:** complaint, ticket and service-request numbers from your bank, telecom and electricity SMS are collected in one card on Money & Bills, with **Copy no.** It shows **"No update for N days • follow up"** in red after a week of silence, and offers a follow-up reminder.
- **Noisy-sender cleanup:** **Blocked & Spam** has a new **Noisy** tab listing the senders who sent you the most promotions in the last 30 days, each with **Block**, **Mute** or **Auto-trash**. Auto-trash only removes that sender's promotions, never its bills, OTPs or order updates.
- **Private notes:** in any chat, **⋮ → Add private note** pins a note to the conversation, such as a landlord's account number or a complaint ID. It shows as a small banner at the top of the chat, is stored encrypted with the rest of MySms' settings, and is never sent.

---

## What's New in v1.0.86 (versionCode 87)

Never miss a deadline. Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions**, no new permissions, and nothing is sent or scheduled without your tap.

- **Renewals & expiries:** **Money & Bills → Overview** now has a **Renewals & returns** card. It lists mobile plans about to expire, DTH and FASTag low-balance alerts, and insurance policies due for renewal, read from your own SMS. A plan you've already recharged drops off the list. **Remind** suggests 9 AM, 2 days before the due date.
- **Return-window reminder:** online orders delivered in the last 30 days (Amazon, Flipkart, Myntra, Meesho, AJIO, Nykaa and others) show until when they can be returned. MySms uses the date in the SMS, or "within N days" if the SMS says so, and otherwise the usual 7 days. **Remind** suggests the morning of the day before the window closes.
- **Gas cylinder tracker:** Indane, HP Gas and Bharat Gas bookings and deliveries are followed in a **Gas cylinder** card, with one-tap **Copy booking no.** After two or more refills, MySms learns how often you rebook, shows *"You usually rebook around 12 Jan"*, and offers a reminder 3 days before.
- **"Today" on the home-screen widget:** the widget now has a line like **"Today • 1 parcel arriving • 2 bills due"**, next to the latest OTP and your next reminder.
- **Reminder dialog:** when it's opened from these cards, it now pre-selects the suggested date and time. You can still change it.

---

## What's New in v1.0.85 (versionCode 86)

Safer sending and less typing. Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions** and no new permissions.

- **Undo Send:** after you tap Send in a chat, a **"Sending… Undo"** bar gives you 5 seconds to take it back, which catches wrong-chat sends and typos. Leaving the chat sends the message straight away. Turn it off in **Settings → 1-Tap Quick-Reply Templates**.
- **OTP-sharing warning:** if a message you're about to send contains a code you received in the last 15 minutes, MySms asks first: *"Banks, delivery agents and customer care never need your OTP by SMS."* Tap **Don't send** to get your text back, or **Send anyway**.
- **Fake-bank warning:** a message that claims to be from a bank (SBI, HDFC, ICICI…) about your account, card or KYC, sent from an ordinary 10-digit mobile number, is flagged: *"Banks never send alerts from an ordinary 10-digit mobile number."*
- **Registered-sender badge:** chats from official business senders (like `VM-HDFCBK-T`) show a small shield next to the name, so you can tell them apart from look-alike senders. Screen readers announce whether it is a registered service, transactional, promotional or government sender.
- **Reply suggestions on every phone:**
  - When the latest message in a chat is from a person, one-tap suggestions such as **"On my way"**, **"Yes"** or **"Call you in 5"** appear above the message box. Tapping one fills the box, and you still tap Send.
  - The same suggestions also appear on the notification's reply on Samsung, Xiaomi and other phones, not just Pixels.
  - They never use emoji, so they don't make your SMS cost more.
- **More copy buttons:** besides train PNRs and courier AWBs, messages now offer **Copy UPI ID**, **Copy UTR**, **Copy order ID**, **Copy ticket no.**, **Copy tracking no.**, **Copy booking ID** and **Copy ref no.**

---

## What's New in v1.0.84 (versionCode 85)

Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions**, no new permissions, and nothing is sent without your tap.

- **Dual SIM:**
  - On Android 10 and later, MySms now sees both SIMs without the phone-state permission, so the SIM picker in the message box appears on dual-SIM phones.
  - Each received message remembers which SIM it arrived on, and a chat replies from that SIM by default (you can still switch).
  - **Retry** now resends from the same SIM the message first went out on.
- **Delivery-day card:** when a parcel is out for delivery, a quiet card in your notifications shows the **delivery OTP**, the **agent's number** with a **Call agent** button, and the **tracking ID**. It disappears when the "delivered" SMS arrives, or at midnight.
- **Travel-day card:** for a train, flight or show booked by SMS, a quiet card appears at 6 AM on the day (or 3 hours before departure, if earlier) with the **PNR**, the details and the departure time. It clears 2 hours after departure.
  - Both cards are on by default and can be turned off in **Settings → Delivery & Travel Day Cards**.
  - Cards never appear for blocked senders or locked conversations, and the OTP is left off when App Lock is on.
- **Free up space:** **Settings → Free Up Space** moves promotions older than 30 days and OTPs older than 7 days to Trash in one tap, and lists the chats with the biggest photos and files so you can open and tidy them. Starred, archived and locked messages are never included, and everything moved can be restored from Trash.

---

## What's New in v1.0.83 (versionCode 84)

Seven small conveniences. Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions** and no new permissions, and nothing is ever sent without your tap.

- **Readable business names:** common Indian sender codes now show the business: `VM-HDFCBK-T` reads **HDFC Bank**, `AD-BESCOM-S` reads **BESCOM**, `JD-ZOMATO-P` reads **Zomato**. About 85 banks, wallets, telecom companies, shops, couriers, travel and utility senders are covered. The original code stays visible under the name, and your own nicknames still come first. Only codes in the official TRAI format are renamed, so a look-alike sender can't borrow a bank's name.
- **Mute for a while:** long-press a conversation, or open ⋮ in a chat, and choose **Mute for a while…**: **1 hour**, **8 hours** or **until 8 AM**. It unmutes by itself. The usual **Mute notifications** still mutes until you turn it off.
- **Edit & resend:** if a message fails to send, tap **Edit** next to **Retry** to put the text back in the message box, fix it and send again.
- **Emoji cost warning:** emoji (and Indian scripts) switch an SMS to Unicode, which fits only 70 characters per part instead of 160. The message box now says so, turns red when the message will be split into several parts, and offers **Remove emoji**.
- **Swipe to call:** **Settings → Swipe Gestures & Archive** has a new **Call** option. Swiping a person's conversation opens the dialer with their number, and you tap Call there.
- **Swipe a notification away to mark it read** (optional, in **Settings → Muted Senders & TRAI 1909 DND**): dismissing a message notification marks that message read without opening MySms.
- **Pinch to zoom:** pinch with two fingers inside a chat to make the message text bigger or smaller for that chat.

---

## What's New in v1.0.82 (versionCode 83)

The second visual polish release. Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions**.

- **Day headers in chats:** messages are now grouped under a small centred header: **Today**, **Yesterday**, a date such as **Thu, 20 Feb** for this year, or **Thu, 20 Feb 2025** for older messages. Screen readers announce the headers as headings.
- **Cleaner timestamps:** with the day shown in the header, each bubble shows just the time, such as **02:35**, next to the delivery status.
- **Tab labels fit:** on 360dp phones the bottom tabs showed **"Messag…"**. Narrow phones now use slightly smaller labels with neutral spacing, so all five labels show in full.
- **Steadier tests:** a background-job test no longer fails when the app's own start-up happens to be running the same cleanup job at that moment.

---

## What's New in v1.0.81 (versionCode 82)

A visual polish release. Nothing about how MySms works has changed, and it still has **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions**.

- **Cleaner chat bubbles:** bubbles are flat, with softer, rounder corners and no outline or drop shadow. A coloured ring now appears only on a selected message or a search match. Bubbles stay blue for sent messages and green for received ones, with black text.
- **Easier on the eyes at night:** in Dark and AMOLED themes the blue and green bubbles use a deeper tint, so a full chat no longer glares. Black text stays above 11.7:1 contrast.
- **Quieter message actions:** **Copy Row**, **Send To** and **Remind** under each message are plain text buttons rather than filled pills, so the message is what stands out. A Remind button with a reminder set, or overdue, is still highlighted.
- **Modern message box:** the reply field is a soft filled pill without an outline. A light ring appears while you type.
- **Lighter inbox:** conversation cards are flat (no shadow) with a fainter outline, avatars are plain colour discs, and the **Show unread** bar blends into the background until you turn it on.
- **Smooth motion:**
  - In the inbox, conversations glide to their new place when a new message moves them to the top, or when one is archived or deleted.
  - In a chat, new messages fade in, and the rest of the chat slides up when a message is deleted.
- **Typography:** message text and previews use tighter, neutral letter spacing, and sender names are a touch crisper.
- **Smoother scrolling:** removing the shadows from every bubble and inbox card means less drawing on each frame.

---

## What's New in v1.0.80 (versionCode 81)

New conveniences plus fixes for non-Pixel phones. Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions**, and nothing is ever sent without your tap.

- **Bank balances at a glance:** Money & Bills → Overview shows the latest balance for each account from your bank (and wallet / FASTag) SMS, with how old it is. Tap a row to open the SMS. Minimum, average, outstanding, loan and reward-points balances are ignored.
- **OTP countdown:** OTP chips show **"4:32 left"**, then **"Expired"**. On Android 8 and later, an OTP notification counts down in its header and disappears when the code expires, so old codes don't pile up.
- **See where links really go:** the real website in every link is shown in **bold**. Scam links put a bank's name at the front, such as `sbi.co.in.verify-kyc.top`, but only the bold part decides where you land. If an unregistered number mentions SBI, HDFC, Amazon, IRCTC and others but links somewhere else, MySms warns you: *"Mentions SBI, but the link goes to verify-kyc.top"*.
- **Works the same on every phone:**
  - **UPI:** payments now open your own UPI app (PhonePe, Paytm, BHIM, your bank or Google Pay) instead of always forcing Google Pay. **Pay UPI** appears only when the bill SMS has a payment link.
  - **Labels:** buttons now say what they do (Tasks, Notes, Document, Email, Translate, Spreadsheet) rather than naming a Google app, and open whatever app you use.
  - **Translate and Maps:** Translate works with Samsung, Xiaomi, Microsoft or DeepL translators. Maps falls back to maps.google.com when no maps app is installed.
  - **App Lock:** if your phone's fingerprint or face unlock reports an error, MySms asks for your screen lock instead of locking you out.
  - **Autostart:** on Xiaomi, Oppo, Vivo, Realme, OnePlus, Samsung and similar phones, Settings has an **Allow Autostart** button, so reminders and the Daily Digest keep working after a restart. MySms also recognises fast-boot restarts.
  - **Notifications:** if notifications are turned off for MySms, the inbox now says so, with a one-tap **Turn on**.
  - **Dark mode:** phone-wide "force dark" no longer recolours MySms, and there's no white flash when opening it in dark mode.
  - **No more crash:** tapping "Set as default SMS app" no longer crashes on devices without an SMS role, such as Wi-Fi tablets.

---

## What's New in v1.0.79 (versionCode 80)

Google Play Protect blocked v1.0.77 as a **"Harmful app"**. MySms has never had internet access, but sending SMS without a tap at the moment of sending is what Google's scanner associates with SMS-fraud apps. This release removes all such sending. Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions**.

- **Scheduled and repeating messages removed:** MySms now sends only when you tap **Send**, or reply from a notification.
  - Any scheduled message still waiting from an earlier version is **cancelled, not sent**. A notification lists what didn't go out, so you can send it yourself.
  - Backups no longer include scheduled messages, and restoring an older backup skips them.
- **MMS read reports are off by default on new installs.** When on, MySms sends one only if the sender asked for it. Existing installs keep their current setting (Settings → **Send read receipts**).
- **Not built:** the planned busy auto-reply and one-tap STOP opt-out would also have sent SMS without a tap at send time.
- **Play Protect may still warn about this version.** Google doesn't say what triggered its verdict, and any app that reads and sends SMS can be flagged when installed from outside Google Play. See **Download & Install** above for what to do.

---

## What's New in v1.0.78 (versionCode 79)

A layout robustness release: every screen now fits at large font sizes, on small phones and in landscape. Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions**.

- **Screen headers grow with your font size:** Money & Bills, Blocked & Spam, Reminders, Starred, Trash, Locked Vault, Trips & Parcels, Automation and the conversation header used a fixed-height bar. At large font sizes the title was cut and the subtitle disappeared. They now grow just enough, and long titles end in "…" instead of wrapping.
- **Contact names have room in conversations:** in a chat with a person, **Mark as read** and **Move sender category** moved into the **⋮** menu on phones, so the name and number show instead of "Raju Car …" and "+…". Call, WhatsApp and Archive stay as buttons. Business and group chats, and tablets, keep all buttons.
- **No more vanishing buttons at large font sizes:** Money's price-hike badge and Pack & Split's **All** / **Clear** buttons were squeezed to nothing. They now keep their size and the text next to them wraps.
- **Onboarding** step numbers are no longer clipped at large font sizes.
- **Checked automatically from now on:** every screen and dialog in the app's 43 screenshot scenarios is now checked at its normal size, on a small 320dp phone at Android's largest (200%) font size, and in landscape. The check fails the build on any clipped text, cut-off element, missing scroll or squeezed-out button.
- **Steadier tests:** UI tests now wait for background work (sharing files, saving redacted screenshots) instead of assuming it finished. Waits allow for a busy machine, so the test suite no longer fails at random.
- **Release notes:** notes for v1.0.71 and earlier moved to `docs/RELEASE_HISTORY.md`. The full history had grown past GitHub's 125,000-character limit for a release description, which made the first v1.0.77 publish fail.

---

## What's New in v1.0.77 (versionCode 78)

Typography, repeating scheduled messages and a sturdier incoming-SMS path. Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions**.

- **Real bold text everywhere:** earlier versions shipped one Regular font file for every weight, so every heading, sender name, unread conversation, button and OTP code that was meant to be bold actually rendered at regular weight. MySms now bundles the real Medium, SemiBold and Bold weights of Plus Jakarta Sans and JetBrains Mono, so titles and names stand out properly.
- **Cleaner labels and numbers:**
  - Timestamps, sender IDs, counts and badges now use the app's own typeface instead of monospace, at a slightly larger 11–12sp. Codes such as OTPs and reference numbers stay monospace.
  - Amounts, times and counts use fixed-width digits so they line up in lists.
  - The ₹ sign and the time picker's clock digits now come from the app font.
  - In a squeezed conversation header (large font on a small phone), the category tag drops its icon instead of cutting off its name.
- **Repeating scheduled messages:** in **Schedule**, choose **Repeat → Weekly** or **Monthly**, for example a rent reminder to your landlord. A new **Pick date & time** option sets the exact day.
  - A monthly message set for the 31st goes out on the last day of shorter months, then returns to the 31st.
  - If the phone was off when a repeat was due, it is skipped rather than sent late in a burst.
  - Cancel the upcoming message to stop the series. Backups keep repeating schedules.
- **Incoming SMS can't be lost on slow phones:** MySms now writes each new SMS to Android's SMS store before decrypting settings, looking up contacts or sorting it. On a cold start of a budget phone that work could take longer than Android allows a message receiver, and the SMS was lost.
- **Fixes:** the Blocked & Spam header said "72-Hour" although TRAI's 1909 window is now 7 days.
- Font licences (SIL Open Font License 1.1) now ship inside the app.

---

## What's New in v1.0.76 (versionCode 77)

A bug-fix and polish release from a full-app review, plus two small additions to existing features. Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions**.

- **Small additions to existing features:**
  - **App Lock grace period** (Settings → App Lock): stay unlocked for 1 or 5 minutes after leaving MySms, or keep the default of locking immediately.
  - **"Reported to 1909 ✓"**: messages you have reported to TRAI 1909 are marked, so you don't report the same spam twice.
  - The 1909 report window now follows TRAI's current **7-day** limit (it was 3 days).
  - Wrong Conversation Lock PINs: after 5 tries, MySms makes you wait before trying again, starting at 30 seconds and doubling with each further miss.

- **Messages are no longer lost or resurrected:**
  - Incoming SMS are written to Android's SMS store before any slow work, so an SMS arriving during a backup restore or large sync can't be dropped.
  - Messages deleted while MySms is not the default SMS app no longer reappear (unread) on the next sync.
  - Background re-classification and contact refresh no longer undo your read / archive / trash changes or a message's sent status.
  - Unsent drafts from a previous SMS app are no longer imported as sent; its failed messages import as Failed so you can retry them.
  - Multi-part SMS with a failed part now show Failed instead of Sent; retrying an older failed message no longer flips straight back to Failed.
  - Scheduled SMS can't be sent twice, and one bad scheduled message no longer blocks the rest.
- **Correct OTP, money and date detection:**
  - Bank alerts with a "Never share OTP" footer or a toll-free number are no longer mistaken for OTPs (and auto-deleted by OTP cleanup); explicit codes such as "OTP is 2045" are detected.
  - "OTP for purchase" messages no longer count as spending, and biller receipts ("we have received your payment") no longer count as income.
  - "15 Dec, 10:30 AM" no longer becomes the year 2010; year-less due dates roll into next year; "6.30 PM" / "7 PM" times are recognised; delivery ranges like "3-5 days" are no longer dates.
  - Brand threads such as Flipkart / Blue Dart now merge correctly; 1909 spam descriptions use whole words.
- **Privacy & security hardening:**
  - Setting the first Conversation Lock PIN and re-enabling the biometric shortcut now require proving it's you; lock PINs work on Android 7.0–7.1.
  - App Lock re-locks if you leave the app while the default-SMS / permission dialog is open.
  - OTPs copied from the thread, Big Screen, OTP tab or parcels are hidden from clipboard previews (Android 13+), and auto-clear also clears a second OTP.
  - The Copy OTP quick-settings tile never shows a previous OTP on the lock screen.
  - The share target refuses files from MySms' own private storage, and the encrypted database refuses to fall back to plaintext.
  - A screenshot can't be marked "redacted" without blacking anything out.
- **Fixes across the app:** opening another conversation keeps your unsent draft and attachments (also across rotation); no crash on "Set default SMS" on devices without the SMS role; correct SMS part counter in New Message; scheduling no longer silently drops attachments; the Money account filter can always be cleared; Daily Digest timing stays correct and tells you when notifications are off; correct MMS delivery-report statuses; audio clips resume after pause; vCard phone numbers after a photo are kept; and smaller fixes to reminders, trash, parcels and inbox selection.
- **MMS fixes:** picture messages land in the right Android conversation, failed or duplicate MMS downloads no longer create empty or doubled messages, more character sets decode correctly (no more garbled non-English text), group MMS keep every participant, and MMS you have trashed no longer notify.
- **More fixes:**
  - Read Aloud finds your text-to-speech engine on Android 11+.
  - Sent SMS now appear in Android's SMS store as Outbox → Sent / Failed, so other apps and backups see the right state.
  - Incoming SMS show the time your phone received them (not the network's clock).
  - Sharing large files to MySms no longer freezes the screen.
  - Restoring a backup no longer overwrites newer reminders, bills, parcels or sender rules on the phone.
  - With App Lock on, tapping Archive or Delete on a notification no longer makes the notification vanish without doing anything.
  - Brand conversation locks set before this version keep working after the brand-merge fix.
  - Copying a very large Money ledger to the clipboard now tells you to export to a file instead.
- **UI polish:** cleaner message timestamps (internal classification codes removed), tighter chips, consistent dialog titles, one-line screen subtitles, tabs that blend with the background, and better TalkBack labels on switches and icons.
- **Installing on non-Pixel phones:** on Xiaomi / Redmi / POCO, Oppo, Vivo, Realme and OnePlus, allow **Autostart** (or "Allow background activity") for MySms and set battery use to **No restrictions**, so scheduled messages, reminders and the Daily Digest fire on time.

---

## What's New in v1.0.75 (versionCode 76)

- **Bundled 28 KB On-Device LiteRT Semantic Intent Classifier (`sms_intent_classifier.tflite`):**
  - Trained and bundled a real 2-layer TFLite v3 (`TFL3`) neural intent model executing natively inside Android's `com.google.ai.edge.litert` (`org.tensorflow.lite.Interpreter`) in sub-millisecond time, 100% offline with zero network permissions and negligible APK overhead (~28 KB).
  - Classifies incoming SMS across 6 semantic intents (`BANK_TRANSACTION_ALERT`, `FUTURE_PRE_DEBIT_NOTICE`, `APPOINTMENT_BOOKING`, `TRAVEL_OR_STAY_BOOKING`, `EVENT_OR_MOVIE_TICKET`, `GENERAL_OR_OTHER`) and reinforces both **Smart Action / Calendar extraction** (`SmartEntityExtractor`) and **Money & Bills future pre-debit detection** (`MoneyAndBillAnalyticsEngine`).
- **Fixed False "Add Appointment to Calendar" on Bank Debit Alerts (`ACH-DR-TP`, `UPI/DR`, Hospital/Salon/Hotel Spend Receipts):**
  - Removed bare case-insensitive `\bdr\.?\b` matching (which misread Indian banking `ACH-DR-TP` / `UPI/DR` debit codes as *"Dr."*) and hardened doctor-name + bank-receipt guards backed by the LiteRT intent veto so completed bank debits never trigger false appointment or hotel booking chips.
- **Fixed Same-Day Past Events Showing as "Upcoming" in Trips & Tickets:**
  - Updated `TripsAndParcelsEngine` to compare events with explicit clock times (e.g., `10-12-26 07:14:58`) against exact current time (`eventStart >= nowMillis`) instead of midnight (`startOfToday`), so earlier-today events accurately move to Past once their time passes while date-only events remain upcoming through the day.

---

## What's New in v1.0.74 (versionCode 75)

- **Fixed Feedback & GitHub Dialog Vertical Cut-Off on Edge-to-Edge & Large-Font Screens:**
  - Replaced the unbounded Material 3 `AlertDialog` with an edge-to-edge-safe `Dialog` (`statusBarsPadding()`, `navigationBarsPadding()`, `imePadding()`) featuring a **pinned compact header**, an **independently scrollable middle body** (`weight(1f, fill = false)`), and a **pinned bottom action bar** (`Close` + `GitHub Issue`) so top category chips (`Bug` / `Idea` / `Other`) and bottom actions are never clipped on Android 15–17 phones, compact `360×640dp` displays, high font scales (`1.3x`–`1.5x`), or when the keyboard is open.
  - Polished button and header labels across **Feedback & GitHub** and **Redact Screenshot** after real-pixel visual stress testing at `1.3x`, `1.35x`, and `1.5x` Android font scales so zero buttons or subtitles truncate with ellipses.
  - Added 7 native Skia Roborazzi visual stress-test goldens (`FeedbackAndRedactorVisualStressTest`) protecting Light/Dark, standard `411×914dp`, Pixel large-font `384×854dp` (`1.35x`), compact `360×640dp` (`1.3x` & `1.5x`), attached screenshot, Screenshot Redactor, and Settings → About MySms layouts.

---

## What's New in v1.0.73 (versionCode 74)

- **100% Offline Feedback, Suggestions & GitHub Repository Integration:**
  - Added **Send Feedback / Suggestions** and **View GitHub Repository (`ddastoor/TRAISms`)** directly in **Settings → About MySms** and a quick **Send Feedback & GitHub** shortcut in the **Inbox ⋮ overflow menu** — preserving **0 `INTERNET` / `ACCESS_NETWORK_STATE` permissions**.
  - Interactive offline Feedback composer supports **Bug**, **Idea**, and **Feedback** with live safe-diagnostics preview (app version, Android API level, device model, Default SMS status — strictly zero SMS bodies, contacts, or phone numbers), **Submit on GitHub** (opens a pre-filled, labeled GitHub Issue in your browser or GitHub app with automatic clipboard preservation if the report exceeds URL length limits), **Share** (works with Gmail/WhatsApp/Email for non-GitHub users), and 1-tap **Copy**.
- **Built-In 100% Offline Screenshot Redactor:**
  - Never auto-captures your screen. When you manually attach a screenshot via Android's zero-permission Photo Picker, tap **Redact Sensitive Info** to draw **irreversible solid blackout boxes** over OTPs, phone numbers, account numbers, or private SMS text (with **Undo** and **Clear**).
  - Exports a fresh **EXIF-stripped PNG copy** without modifying the original photo: **Apply** attaches it directly for **Share**, and **Save to Photos** writes a clean copy to `Pictures/MySms` (zero-permission `MediaStore` on Android 10+) so it appears first when tapping **Attach files** in GitHub's issue editor.
  - **Public-Issue Safety Guard:** Prompts to **Redact Screenshot** before opening GitHub if an attached screenshot has not been redacted yet, and automatically saves already-redacted screenshots to `Pictures/MySms` when tapping **Submit on GitHub**.
  - Added structured `.github/ISSUE_TEMPLATE/` forms (`bug_report.yml`, `feature_request.yml`, `config.yml`) and fixed Robolectric Compose dispatcher teardown hygiene so all 415 JVM/Robolectric/Roborazzi tests pass cleanly in CI.

---

## What's New in v1.0.72 (versionCode 73)

- **Built-In 100% Offline Screenshot Redactor for Feedback & GitHub Issues:**
  - When a user manually attaches a screenshot inside **Feedback & GitHub**, MySms now provides a built-in full-screen **Redact Sensitive Info** tool (never auto-captures the screen; zero storage or internet permissions).
  - Drag your finger to draw **irreversible solid blackout boxes** over OTPs, phone numbers, account numbers, or private SMS text, with **Undo** and **Clear** controls.
  - Exporting generates a fresh **EXIF-stripped PNG copy** (never mutating the original screenshot): **Apply** attaches it directly for **Share**, and **Save to Photos** saves a clean copy to `Pictures/MySms` via zero-permission `MediaStore` (Android 10+) so it appears first when tapping **Attach files** inside GitHub's issue editor.
  - **Public-Issue Safety Guard:** If a screenshot is attached without redaction yet, tapping **Submit on GitHub** asks whether to **Redact Screenshot** first or **Continue to GitHub**. If already redacted, tapping **Submit on GitHub** ensures a clean copy is saved to `Pictures/MySms` before opening the pre-filled GitHub Issue.
- **Fixed Feedback Dialog Layout Stability:**
  - Fixed a Material 3 `AlertDialog` width/remeasure loop on standard 411dp+ phone screens by using explicit dialog width constraints (`DialogProperties(usePlatformDefaultWidth = false)`) and a crisp single-row category selector (`Bug` / `Idea` / `Feedback`).

---

---

## Older Releases

Release notes for v1.0.71 and earlier are in [docs/RELEASE_HISTORY.md](docs/RELEASE_HISTORY.md). They were moved out of this file because GitHub limits a release description to 125,000 characters.
