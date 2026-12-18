"""v1.0.104 removed Money & Bills, Automation & Digest and Trips & Parcels; v1.0.105 removed the conversation Money
tab and the bill-due chips; v1.0.106 removed Expense pack & split and the "Pay via UPI" chip.

These checks keep them gone (no screen, route, menu item, tab, chip, action, shortcut, worker, table or setting left
half-wired) and keep the update from v1.0.103 safe: the tables are dropped by a migration, and leftover jobs and
notification channels are cleared at start-up.
"""

from __future__ import annotations

import json
import re
import unittest
from pathlib import Path

REPO = Path(__file__).resolve().parents[3]
MAIN = REPO / "app" / "src" / "main"
JAVA = MAIN / "java" / "com" / "example"
SCHEMAS = REPO / "app" / "schemas" / "com.example.data.db.TraiSmsDatabase"

REMOVED_FILES = [
    "ui/finance/MoneyAndBillsScreen.kt",
    "ui/finance/BudgetCards.kt",
    "ui/finance/LifeAdminCards.kt",
    "ui/travel/TripsAndParcelsScreen.kt",
    "ui/automation/AutomationAndDigestScreen.kt",
    "domain/finance/MoneyAndBillAnalyticsEngine.kt",
    "domain/finance/BudgetEngine.kt",
    "domain/finance/LifeAdminEngine.kt",
    "domain/finance/NotABillMemory.kt",
    "domain/finance/PendingRefundTrackerEngine.kt",
    "domain/finance/SubscriptionAndAutoPayEngine.kt",
    "domain/automation/DailyDigestEngine.kt",
    "domain/automation/InboxAutomationEngine.kt",
    "domain/travel/TripsAndParcelsEngine.kt",
    "data/sms/BudgetAlertNotifier.kt",
    "data/sms/DayCardNotifier.kt",
    "worker/DailyDigestWorker.kt",
    "worker/TravelDayCardWorker.kt",
    "domain/finance/ExpensePackAndSplitEngine.kt",
    "domain/finance/MoneyTextParser.kt",
]
REMOVED_TABLES = ["bill_payment_states", "parcel_delivery_states", "automation_rules"]
REMOVED_SYMBOLS = [
    "MoneyAndBillsRoute",
    "TripsAndParcelsRoute",
    "AutomationAndDigestRoute",
    "MoneyAndBillAnalyticsEngine",
    "TripsAndParcelsEngine",
    "InboxAutomationEngine",
    "DailyDigestEngine",
    "BillPaymentStateEntity",
    "ParcelDeliveryStateEntity",
    "AutomationRuleEntity",
    "moneyBillsLockEnabled",
    "dailyDigestEnabled",
    "monthlyBudgets",
    "notABillRules",
    "ACTION_SHORTCUT_MONEY_BILLS",
    "ExpensePackAndSplitEngine",
    "MoneyTextParser",
    "UPI_PAY",
    "launchUpiPay",
    "buildUpiPayIntent",
    "thread_batch_pack_split",
]


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


class RemovedMoneyTripsAutomationSpec(unittest.TestCase):
    def test_feature_files_are_gone(self) -> None:
        for rel in REMOVED_FILES:
            self.assertFalse((JAVA / rel).exists(), rel)
        self.assertFalse((MAIN / "res" / "drawable" / "ic_shortcut_money.xml").exists())

    def test_no_code_or_resource_still_names_the_removed_features(self) -> None:
        hits = []
        for path in list(JAVA.rglob("*.kt")) + list((MAIN / "res").rglob("*.xml")):
            text = read(path)
            for symbol in REMOVED_SYMBOLS:
                if re.search(rf"\b{symbol}\b", text):
                    hits.append(f"{path.relative_to(REPO)}: {symbol}")
        self.assertEqual([], hits)
        strings = read(MAIN / "res" / "values" / "strings.xml")
        for name in ("money_and_bills_title", "trips_and_parcels_title", "automation_and_digest_title", "shortcut_money_short"):
            self.assertNotIn(f'name="{name}"', strings)
        messages = read(JAVA / "ui" / "messages" / "MessagesScreen.kt")
        for tag in ("menu_money_and_bills", "menu_trips_and_parcels", "menu_automation_rules", "txn_money_summary_strip", "svc_trips_parcels_strip"):
            self.assertNotIn(tag, messages)
        self.assertNotIn("SHORTCUT_MONEY_BILLS", read(MAIN / "res" / "xml" / "shortcuts.xml"))

    def test_database_v12_drops_the_feature_tables_with_a_migration(self) -> None:
        db = read(JAVA / "data" / "db" / "TraiSmsDatabase.kt")
        self.assertRegex(db, r"version\s*=\s*12")
        migration = re.search(r"val MIGRATION_11_12: Migration = object : Migration\(11, 12\) \{(.*?)\n        \}", db, re.S)
        self.assertIsNotNone(migration)
        for table in REMOVED_TABLES:
            self.assertIn(f'db.execSQL("DROP TABLE IF EXISTS `{table}`")', migration.group(1))
        # Nothing else changes in v12: the migration only drops, and never falls back to wiping the database.
        self.assertNotIn("CREATE TABLE", migration.group(1))
        self.assertNotIn("fallbackToDestructiveMigration", db)
        self.assertIn(".addMigrations(*ALL_MIGRATIONS)", db)
        self.assertIn("MIGRATION_10_11, MIGRATION_11_12", db)

        v11 = {e["tableName"]: e for e in json.loads(read(SCHEMAS / "11.json"))["database"]["entities"]}
        v12 = {e["tableName"]: e for e in json.loads(read(SCHEMAS / "12.json"))["database"]["entities"]}
        self.assertEqual(set(v11) - set(v12), set(REMOVED_TABLES))
        self.assertEqual(set(v12) - set(v11), set())
        for table, entity in v12.items():
            self.assertEqual(entity, v11[table], f"{table} must be unchanged in v12")

    def test_update_clears_leftover_jobs_and_notification_channels_at_start_up(self) -> None:
        app = read(JAVA / "TraiSmsApp.kt")
        self.assertIn("WorkScheduler.cancelRemovedFeatureWork(this@TraiSmsApp)", app)
        self.assertIn("SmsNotificationHelper.deleteRemovedFeatureChannels(this@TraiSmsApp)", app)
        scheduler = read(JAVA / "worker" / "WorkScheduler.kt")
        self.assertIn('"traisms_daily_digest_work"', scheduler)
        self.assertIn('"com.example.worker.DailyDigestWorker"', scheduler)
        self.assertIn('"com.example.worker.TravelDayCardWorker"', scheduler)
        notifications = read(JAVA / "data" / "sms" / "SmsNotificationHelper.kt")
        for channel in ("traisms_daily_digest_v1", "traisms_budgets_v1", "traisms_day_cards_v1"):
            self.assertIn(f'"{channel}"', notifications)
        # Old settings and backups still carry the removed keys: both decoders must skip unknown keys.
        self.assertIn("ignoreUnknownKeys = true", read(JAVA / "data" / "crypto" / "BackupCryptoEngine.kt"))
        self.assertIn("ignoreUnknownKeys = true", read(JAVA / "data" / "crypto" / "EncryptedSettingsStore.kt"))

    def test_conversation_money_tab_and_bill_due_chips_are_gone(self) -> None:
        info = read(JAVA / "ui" / "thread" / "ThreadSearchAndInfoComponents.kt")
        self.assertNotIn("info_tab_amounts", info)
        self.assertNotIn("MoneyTextParser", info)
        self.assertIn("coerceIn(0, 2)", info)
        insights = read(JAVA / "domain" / "classifier" / "ThreadInsightsAndSearchEngine.kt")
        self.assertNotIn("amounts", insights)
        self.assertNotIn("ThreadAmountItem", insights)
        extractor = read(JAVA / "domain" / "classifier" / "SmartEntityExtractor.kt")
        self.assertNotIn("BILL_DUE", extractor)
        self.assertNotIn("Remind Bill Due", extractor)
        self.assertNotIn("billContextRegex", extractor)

    def test_expense_split_and_upi_pay_chip_are_gone(self) -> None:
        self.assertFalse((JAVA / "domain" / "finance").exists(), "nothing of the money package is left")
        self.assertNotIn("Expense pack", read(JAVA / "ui" / "thread" / "ThreadDetailScreen.kt"))
        extractor = read(JAVA / "domain" / "classifier" / "SmartEntityExtractor.kt")
        for gone in ("extractUpiChip", "upiUriRegex", "upi://pay"):
            self.assertNotIn(gone, extractor)
        # UPI IDs can still be copied; only paying from a message is gone.
        self.assertIn('label = "Copy UPI ID"', extractor)
        qr = read(JAVA / "ui" / "common" / "QrCodeDialog.kt")
        self.assertNotIn("UPI app", qr)
        self.assertNotIn("SmartEntityKind.UPI", qr)


if __name__ == "__main__":
    unittest.main()
