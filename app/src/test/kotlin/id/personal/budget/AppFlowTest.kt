package id.personal.budget

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import id.personal.budget.core.money.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Uses the app the way a person would, from first launch to deleting an entry. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h850dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppFlowTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val app get() = RuntimeEnvironment.getApplication() as BudgetApp
    private val book get() = app.money.book.value!!
    private fun left(name: String) = book.balance(InBudget(book.budgets.values.single { it.name == name }.id))

    private fun waitFor(text: String) =
        ui.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)
    private fun scrollTo(node: SemanticsNodeInteraction) {
        // Items outside a scrolling area, such as tabs, cannot be scrolled to and are already visible.
        try { node.performScrollTo() } catch (_: AssertionError) {}
    }
    private fun tap(text: String) {
        waitFor(text)
        val node = ui.onAllNodes(hasText(text) and hasClickAction()).onFirst()
        scrollTo(node)
        node.performClick()
        ui.waitForIdle()
    }
    private fun type(field: String, text: String) {
        waitFor(field)
        val node = ui.onNode(hasText(field, substring = true) and hasSetTextAction())
        scrollTo(node)
        node.performTextReplacement(text)
    }
    private fun choose(field: String, option: String) {
        ui.onNode(hasText(field) and hasClickAction()).performScrollTo().performClick()
        waitFor(option)
        ui.onAllNodes(hasText(option) and hasClickAction()).onLast().performClick()
        ui.waitForIdle()
    }
    /** Saves a picture for people to look at, if a folder was given with -Dscreenshots. */
    private fun picture(name: String) {
        val folder = System.getProperty("screenshots") ?: return
        ui.waitForIdle()
        File(folder).mkdirs()
        File(folder, "$name.png").outputStream().use {
            ui.onAllNodes(isRoot()).onLast().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 90, it)
        }
    }
    private fun waitUntil(condition: () -> Boolean) = ui.waitUntil(10_000) { condition() }

    @Test fun `first launch to daily use`() {
        type("BCA balance", "1000000")
        type("Total unpaid card balance", "200000")
        picture("1-opening")
        tap("Start")
        waitFor("Left to spend")
        assertEquals(800_000, book.balance(Unassigned))
        assertEquals(200_000, book.balance(CardReserve))

        // Income leads to the split screen, and the split to the checklist.
        tap("+  Add")
        tap("Income")
        type("Amount", "5000000")
        choose("Into account", "BCA")
        tap("Save")
        waitFor("Left unassigned")
        type("Lunch & snacks", "9999999")
        waitFor("more than is available")
        ui.onNodeWithText("Save split").assertIsNotEnabled()
        type("Lunch & snacks", "800000")
        type("Weekends", "600000")
        type("Breakfast", "400000")
        picture("2-split")
        tap("Save split")
        waitFor("Make each transfer")
        picture("3-transfers")
        ui.onAllNodesWithText("Done").onFirst().performClick()
        tap("Record")
        waitUntil { book.openTasks().size == 1 }
        assertEquals(800_000, book.balance(InAccount(book.accounts.values.single { it.name == "GoPay" }.id)))
        ui.onNodeWithContentDescription("Back").performClick()
        waitFor("400.000 waiting to transfer")

        // Overspending leads to the cover screen. GoPay preselects Lunch.
        tap("+  Add")
        type("Amount", "830000")
        choose("From account", "GoPay")
        waitFor("-Rp30.000 after this")
        type("Shop or person", "Kopi Kenangan")
        picture("4-add")
        tap("Save")
        waitFor("needs Rp30.000")
        picture("5-cover")
        tap("Use Rp30.000 from Weekends")
        tap("Save")
        waitUntil { left("Lunch & snacks") == 0L && left("Weekends") == 570_000L }

        // Card installment.
        waitFor("Left to spend")
        tap("+  Add")
        tap("Card")
        type("Amount", "1000000")
        tap("Installment")
        type("Number of months", "3")
        choose("Budget", "Weekends")
        waitFor("then Rp333.334")
        picture("6-installment")
        tap("Save")
        waitFor("Installments still to come")
        picture("7-home")

        // Find it in history, delete it, and undo.
        ui.onNode(hasText("History") and hasClickAction()).performClick()
        type("Search", "kenangan")
        picture("8-history")
        tap("Kopi Kenangan")
        picture("9-details")
        tap("Delete")
        ui.onAllNodesWithText("Delete").onLast().performClick()
        waitUntil { left("Lunch & snacks") == 830_000L }
        tap("Undo")
        waitUntil { left("Lunch & snacks") == 0L }

        // Changing it to another budget through Edit keeps everything else.
        tap("Kopi Kenangan")
        tap("Edit")
        choose("Budget", "Weekends")
        tap("Save")
        waitUntil { left("Weekends") == 570_000L - 830_000L }
        assertEquals(830_000, left("Lunch & snacks"))
        waitFor("Weekends needs Rp260.000")
        tap("Decide later")
        assertEquals(0, book.imbalance)

        // Android may recreate the app at any time, for example when dark mode changes.
        ui.activityRule.scenario.recreate()
        waitFor("Kopi Kenangan")
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNode(hasText("Home") and hasClickAction()).performClick()
        waitFor("Weekends is overspent by Rp260.000")
        picture("12-overspent")
    }

    @Test @Config(qualifiers = "+night") fun `running installments at first launch`() {
        type("BCA balance", "3000000")
        type("Total unpaid card balance", "900000")
        tap("Add an installment")
        ui.onNodeWithText("Start").assertIsNotEnabled()
        type("What was it?", "Laptop")
        type("Monthly amount", "100000")
        type("Months left", "6")
        choose("Budget that pays for it", "Weekends")
        picture("13-running-dark")
        tap("Start")
        waitFor("Left to spend")
        // Whether this month's installment is already due depends on today's date; the total does not.
        assertEquals(900_000, book.balance(CardReserve) + book.upcomingInstallments().sumOf { it.amount })
        assertEquals(0, book.imbalance)
    }

    @Test fun `account can be added and corrected`() {
        tap("Start")
        waitFor("Left to spend")
        ui.onNode(hasText("Settings") and hasClickAction()).performClick()
        tap("Accounts")
        tap("Add account")
        type("Name", "Cash")
        tap("Save")
        waitUntil { book.accounts.size == 4 }
        waitFor("Cash")
        tap("Cash")
        tap("Correct balance")
        type("Real amount", "50000")
        tap("Correct")
        waitUntil { book.balance(Unassigned) == 50_000L }
        picture("10-accounts")
        ui.onNodeWithContentDescription("Back").performClick()

        listOf(
            "Budgets" to "Tap a budget", "Backup and export" to "only on this phone", "Notification access" to "Battery optimisation",
            "Apps to record" to "0 chosen", "Samples" to "0 captured",
        ).forEach { (screen, content) ->
            tap(screen)
            waitFor(content)
            ui.onNodeWithContentDescription("Back").performClick()
        }
        picture("11-settings")
    }
}
