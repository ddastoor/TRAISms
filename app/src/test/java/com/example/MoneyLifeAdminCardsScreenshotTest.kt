package com.example

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.domain.finance.BudgetCategory
import com.example.domain.finance.LifeAdminEngine
import com.example.ui.finance.ComplaintsCard
import com.example.ui.finance.GasCylinderCard
import com.example.ui.finance.MonthlyBudgetsCard
import com.example.ui.finance.RenewalsAndReturnsCard
import com.example.ui.theme.TraiSmsTheme
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.util.TimeZone
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Goldens for the Money tab's life-admin and budget cards (renewals & returns, gas cylinder, complaints, budgets), in
 * light at normal text size and dark at 1.5x text: the large-font layout once squeezed titles into a sliver and lost
 * buttons. Fixed clock and time zone, so the dates are stable.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h2000dp-xhdpi")
class MoneyLifeAdminCardsScreenshotTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val now = 1_796_970_600_000L // 11 Dec 2026, 06:30 UTC
    private val roborazziOptions = RoborazziOptions(
        compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.02f)
    )
    private var savedTimeZone: TimeZone? = null

    @Before
    fun pinTimeZone() {
        savedTimeZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @After
    fun restoreTimeZone() {
        savedTimeZone?.let { TimeZone.setDefault(it) }
    }

    private fun screenshotPath(fileName: String): String {
        val cwd = File(System.getProperty("user.dir") ?: ".")
        val moduleDir = if (File(cwd, "src/test").isDirectory) cwd else File(cwd, "app")
        val target = File(moduleDir, "src/test/screenshots/$fileName")
        target.parentFile?.mkdirs()
        return target.path
    }
    private val day = 86_400_000L

    private fun sms(id: Long, sender: String, body: String, ageDays: Long) = SmsMessageEntity(
        id = id, threadKey = sender, rawAddress = sender, body = body, bodySha256 = "sc_$id",
        timestampMillis = now - ageDays * day, isIncoming = true, isRead = true, category = SmsCategory.SERVICE
    )

    private val messages = listOf(
        sms(1, "JX-JIOPAY-S", "Your Jio plan validity ends on 14 Dec 2026. Recharge now to continue.", 2),
        sms(2, "VM-FASTAG-T", "Your FASTag balance is low (Rs 85). Please recharge to avoid penalty.", 1),
        sms(3, "VM-HDFCLI-S", "Your policy 12345 is due for renewal on 20-12-2026. Pay premium online.", 5),
        sms(4, "VM-FLPKRT-S", "Your Flipkart order was delivered. Returnable within 10 days.", 3),
        sms(5, "VM-MYNTRA-S", "Your Myntra order is delivered. Return window open till 30 Dec 2026.", 1),
        sms(6, "VM-INDANE-S", "Your Indane LPG refill has been delivered. Cash memo 556677.", 40),
        sms(7, "VM-INDANE-S", "Indane refill booking confirmed. Booking no. 778899002. Delivery in 2 days.", 1),
        sms(8, "VM-BESCOM-S", "Your complaint no. 4589123 is registered. We will resolve soon.", 12),
        sms(9, "AX-AIRTEL-S", "Service request SR778812 has been resolved. Thank you.", 2)
    )

    @Composable
    private fun Cards() {
        val life = LifeAdminEngine.analyze(messages, nowMillis = now)
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(12.dp)
        ) {
            RenewalsAndReturnsCard(life.renewals, life.returnWindows, onOpenMessage = {}, onRemind = {})
            life.gasCylinder?.let { GasCylinderCard(it, onOpenMessage = {}, onCopyBookingNumber = {}, onRemind = {}) }
            ComplaintsCard(life.complaints, now, onOpenMessage = {}, onCopyNumber = {}, onRemind = {})
            MonthlyBudgetsCard(
                budgets = mapOf(BudgetCategory.FOOD_DELIVERY.name to 4000.0, BudgetCategory.FUEL.name to 3000.0, BudgetCategory.SHOPPING.name to 10000.0),
                spend = mapOf(BudgetCategory.FOOD_DELIVERY to 3420.0, BudgetCategory.FUEL to 3350.0, BudgetCategory.SHOPPING to 2100.0),
                onEdit = {}
            )
        }
    }

    private fun cards(name: String, dark: Boolean, scale: Float) {
        composeRule.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale = scale)) {
                TraiSmsTheme(darkTheme = dark) { Cards() }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage(filePath = screenshotPath("$name.png"), roborazziOptions = roborazziOptions)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h1000dp-xhdpi")
    fun lifeAdminAndBudgetCardsLight() = cards("money_life_admin_cards_light", false, 1f)

    @Test
    fun lifeAdminAndBudgetCardsDarkLargeFont() = cards("money_life_admin_cards_dark_1_5x_font", true, 1.5f)
}
