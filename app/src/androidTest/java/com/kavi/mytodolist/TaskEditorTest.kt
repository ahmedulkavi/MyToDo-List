package com.kavi.mytodolist

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.IdlingPolicies
import androidx.test.platform.app.InstrumentationRegistry
import java.util.Calendar
import java.util.UUID
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class TaskEditorTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val master = IdlingPolicies.getMasterIdlingPolicy()
    private val resource = IdlingPolicies.getDynamicIdlingResourceErrorPolicy()

    @Before fun allowSlowTimeInput() {
        // Software-only emulators can take over a minute to render the first Material time input.
        IdlingPolicies.setMasterPolicyTimeout(150, TimeUnit.SECONDS)
        IdlingPolicies.setIdlingResourceTimeout(120, TimeUnit.SECONDS)
    }

    @After fun restoreTimeouts() {
        IdlingPolicies.setIdlingResourceTimeout(resource.idleTimeout, resource.idleTimeoutUnit)
        IdlingPolicies.setMasterPolicyTimeout(master.idleTimeout, master.idleTimeoutUnit)
    }

    @Test fun addingFromUnscheduledPersistsWithoutADateAndCanReopenScheduleControls() {
        val store = Tasks(InstrumentationRegistry.getInstrumentation().targetContext)
        val title = "Read later ${UUID.randomUUID().toString().take(8)}"
        val unscheduled = hasText("Unscheduled") and isToggleable()
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("+ Add task"))
                compose.onNodeWithText("+ Add task").performClick()
                compose.onNode(unscheduled).assertIsOn()
                compose.onNode(hasSetTextAction()).performTextInput(title)
                compose.onNodeWithText("Add task").performClick()
                compose.onNodeWithText("New task").assertDoesNotExist()
                assertNull(store.all().single { it.title == title }.due)
                scenario.recreate()
                compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(title))
                compose.onNodeWithText(title).performClick()
                compose.onNode(unscheduled).assertIsOn().performClick().assertIsOff()
                compose.onAllNodes(hasSetTextAction()).assertCountEquals(3)
                compose.onNode(unscheduled).performClick()
                compose.onNode(hasSetTextAction()).assertTextContains(title)
                compose.onNodeWithText("Cancel").performClick()
            }
        } finally {
            store.all().filter { it.title == title }.forEach { store.remove(it) }
        }
    }

    @Test fun cancellingDiscardsEditsAndSavingUpdatesTheSameTask() {
        val store = Tasks(InstrumentationRegistry.getInstrumentation().targetContext)
        val due = calendar(System.currentTimeMillis()).apply {
            add(Calendar.DATE, -1)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val original = Task(UUID.randomUUID().toString(), "Review notes", due)
        check(store.save(original))
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                compose.onNodeWithText(original.title).performClick()
                compose.onNodeWithText("Edit task").assertIsDisplayed()
                val name = hasSetTextAction() and hasText(original.title)
                compose.onNode(name).performTextReplacement("Discard this")
                compose.onNodeWithText("Cancel").performClick()
                compose.onNodeWithText(original.title).performClick()
                compose.onNode(name).performTextReplacement("Review meeting notes")
                compose.onNodeWithText("+ Add subtask").performScrollTo().performClick()
                compose.onNode(hasSetTextAction() and isFocused()).performTextReplacement("Check dates")
                compose.onNodeWithText("Save changes").performClick()
                compose.onNodeWithText("Edit task").assertDoesNotExist()
                compose.onNodeWithText("Check dates").assertIsOff().performClick()
                compose.onNodeWithText("Check dates").assertIsOn()
                scenario.recreate()
                compose.onNodeWithText("Review meeting notes").assertIsDisplayed()
                compose.onNodeWithText("Check dates").assertIsOn()
                val saved = store.all().single { it.id == original.id }
                assertEquals(original.copy(title = "Review meeting notes"), saved.copy(subtasks = emptyList()))
                assertEquals("Check dates", saved.subtasks.single().title)
                compose.onNodeWithText("Check dates").performClick().assertIsOff()
                compose.onNodeWithText("Review meeting notes").performClick()
                compose.onNodeWithContentDescription("Remove subtask 1").performScrollTo().performClick()
                compose.onNodeWithText("Save changes").performClick()
                compose.onNodeWithText("Check dates").assertDoesNotExist()
                assertEquals(original.copy(title = "Review meeting notes"), store.all().single { it.id == original.id })
            }
        } finally {
            store.remove(original)
        }
    }
}
