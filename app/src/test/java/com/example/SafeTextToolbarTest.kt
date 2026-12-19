package com.example

import android.content.Context
import android.view.ActionMode
import android.view.Menu
import android.view.MenuInflater
import android.view.View
import android.widget.PopupMenu
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.test.core.app.ApplicationProvider
import com.example.ui.components.SafeTextToolbar
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SafeTextToolbarTest {

    private lateinit var context: Context
    private lateinit var hostView: View

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        hostView = View(context)
    }

    private class FakeFloatingActionMode(
        private val menu: Menu,
        private val onFinishCallback: (ActionMode) -> Unit
    ) : ActionMode() {
        var finishCallCount = 0
            private set

        override fun setTitle(title: CharSequence?) {}
        override fun setTitle(resId: Int) {}
        override fun setSubtitle(subtitle: CharSequence?) {}
        override fun setSubtitle(resId: Int) {}
        override fun setCustomView(view: View?) {}
        override fun invalidate() {}

        override fun finish() {
            finishCallCount++
            // Simulate AOSP FloatingActionMode.finish() which unconditionally invokes onDestroyActionMode
            onFinishCallback(this)
        }

        override fun getMenu(): Menu = menu
        override fun getTitle(): CharSequence = ""
        override fun getSubtitle(): CharSequence = ""
        override fun getCustomView(): View? = null
        override fun getMenuInflater(): MenuInflater = MenuInflater(menu.javaClass.let { ApplicationProvider.getApplicationContext() })
    }

    @Test
    fun pasteActionWithReentrantHide_finishesFloatingActionModeExactlyOnce() {
        var capturedCallback: ActionMode.Callback? = null
        var createdMode: FakeFloatingActionMode? = null
        val menu = PopupMenu(context, hostView).menu

        val toolbar = SafeTextToolbar(
            view = hostView,
            actionModeStarter = { _, callback, _ ->
                capturedCallback = callback
                val mode = FakeFloatingActionMode(menu) { finishingMode ->
                    callback.onDestroyActionMode(finishingMode)
                }
                callback.onCreateActionMode(mode, menu)
                createdMode = mode
                mode
            }
        )

        var pasteExecuted = 0
        toolbar.showMenu(
            rect = Rect(10f, 10f, 100f, 50f),
            onPasteRequested = {
                pasteExecuted++
                // Simulate Compose TextFieldSelectionManager.paste() calling textToolbar.hide()
                toolbar.hide()
            }
        )

        assertEquals(TextToolbarStatus.Shown, toolbar.status)
        val pasteItem = menu.findItem(SafeTextToolbar.MENU_ITEM_PASTE)
        val callback = requireNotNull(capturedCallback)
        val mode = requireNotNull(createdMode)

        // Clicking Paste triggers both safeFinish() and the re-entrant toolbar.hide() inside onPasteRequested
        callback.onActionItemClicked(mode, pasteItem)
        // Additional hide() calls (e.g., on focus loss or tab switch) must also be no-ops
        toolbar.hide()
        toolbar.hide()

        assertEquals(1, pasteExecuted)
        assertEquals(
            "FloatingActionMode.finish() must be called at most once to prevent DecorView unexpected ActionMode errors",
            1,
            mode.finishCallCount
        )
        assertEquals(TextToolbarStatus.Hidden, toolbar.status)
    }

    @Test
    fun systemDestroyedActionMode_doesNotCallFinishWhenHideCalledLater() {
        var capturedCallback: ActionMode.Callback? = null
        var createdMode: FakeFloatingActionMode? = null
        val menu = PopupMenu(context, hostView).menu

        val toolbar = SafeTextToolbar(
            view = hostView,
            actionModeStarter = { _, callback, _ ->
                capturedCallback = callback
                val mode = FakeFloatingActionMode(menu) { finishingMode ->
                    callback.onDestroyActionMode(finishingMode)
                }
                callback.onCreateActionMode(mode, menu)
                createdMode = mode
                mode
            }
        )

        toolbar.showMenu(
            rect = Rect(0f, 0f, 50f, 30f),
            onCopyRequested = {}
        )

        val callback = requireNotNull(capturedCallback)
        val mode = requireNotNull(createdMode)

        // System destroys the ActionMode directly (e.g., window focus lost or back gesture)
        callback.onDestroyActionMode(mode)
        assertEquals(TextToolbarStatus.Hidden, toolbar.status)

        // Later Compose calls hide()
        toolbar.hide()
        assertEquals(0, mode.finishCallCount)
    }
}
