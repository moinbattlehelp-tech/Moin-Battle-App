package com.example.ui.components

import android.os.Build
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.roundToInt

/**
 * Idempotent [TextToolbar] implementation that prevents duplicate [ActionMode.finish] calls on
 * Android's [ActionMode.TYPE_FLOATING] (`FloatingActionMode`).
 *
 * In AOSP, `FloatingActionMode.finish()` does not guard against multiple invocations; when
 * Jetpack Compose's selection callbacks invoke `textToolbar.hide()` and `onActionItemClicked`
 * subsequently calls `mode.finish()` (or when window focus/navigation changes while an action
 * item is being processed), `DecorView` logs:
 * `E/DecorView: Destroying unexpected ActionMode instance of TYPE_FLOATING; ... was not the current floating action mode! Expected null`.
 *
 * [SafeTextToolbar] tracks every started [ActionMode] in a weak set and guarantees that
 * [ActionMode.finish] is invoked at most once per instance.
 */
class SafeTextToolbar(
    private val view: View,
    private val actionModeStarter: (View, ActionMode.Callback, Int) -> ActionMode? = { targetView, callback, type ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            targetView.startActionMode(callback, type)
        } else {
            targetView.startActionMode(callback)
        }
    }
) : TextToolbar {

    private var actionMode: ActionMode? = null
    private val finishedModes: MutableSet<ActionMode> =
        Collections.newSetFromMap(WeakHashMap<ActionMode, Boolean>())

    private var contentRect: Rect = Rect.Zero
    private var onCopyRequested: (() -> Unit)? = null
    private var onPasteRequested: (() -> Unit)? = null
    private var onCutRequested: (() -> Unit)? = null
    private var onSelectAllRequested: (() -> Unit)? = null

    override var status: TextToolbarStatus = TextToolbarStatus.Hidden
        private set

    override fun showMenu(
        rect: Rect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?
    ) {
        this.contentRect = rect
        this.onCopyRequested = onCopyRequested
        this.onPasteRequested = onPasteRequested
        this.onCutRequested = onCutRequested
        this.onSelectAllRequested = onSelectAllRequested

        if (onCopyRequested == null &&
            onPasteRequested == null &&
            onCutRequested == null &&
            onSelectAllRequested == null
        ) {
            hide()
            return
        }

        val current = actionMode
        if (current == null || finishedModes.contains(current)) {
            actionMode = null
            status = TextToolbarStatus.Shown
            val callback = createCallback()
            val started = try {
                actionModeStarter(view, callback, ActionMode.TYPE_FLOATING)
            } catch (_: Throwable) {
                null
            }
            if (started != null) {
                actionMode = started
            } else {
                status = TextToolbarStatus.Hidden
            }
        } else {
            status = TextToolbarStatus.Shown
            try {
                current.invalidate()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    current.invalidateContentRect()
                }
            } catch (_: Throwable) {
                // Ignore if system already invalidated/closed the floating toolbar
            }
        }
    }

    override fun hide() {
        status = TextToolbarStatus.Hidden
        val current = actionMode
        actionMode = null
        clearCallbacks()
        safeFinish(current)
    }

    private fun safeFinish(mode: ActionMode?) {
        if (mode == null) return
        if (actionMode === mode) {
            actionMode = null
        }
        status = TextToolbarStatus.Hidden
        if (finishedModes.add(mode)) {
            try {
                mode.finish()
            } catch (_: Throwable) {
                // Guard against platform view detach races
            }
        }
    }

    private fun clearCallbacks() {
        onCopyRequested = null
        onPasteRequested = null
        onCutRequested = null
        onSelectAllRequested = null
    }

    internal fun updateMenuItems(menu: Menu) {
        syncMenuItem(menu, MENU_ITEM_COPY, android.R.string.copy, ORDER_COPY, onCopyRequested != null)
        syncMenuItem(menu, MENU_ITEM_PASTE, android.R.string.paste, ORDER_PASTE, onPasteRequested != null)
        syncMenuItem(menu, MENU_ITEM_CUT, android.R.string.cut, ORDER_CUT, onCutRequested != null)
        syncMenuItem(menu, MENU_ITEM_SELECT_ALL, android.R.string.selectAll, ORDER_SELECT_ALL, onSelectAllRequested != null)
    }

    private fun syncMenuItem(
        menu: Menu,
        itemId: Int,
        titleRes: Int,
        order: Int,
        enabled: Boolean
    ) {
        val existing = menu.findItem(itemId)
        if (enabled) {
            if (existing == null) {
                menu.add(0, itemId, order, titleRes)
                    .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            }
        } else if (existing != null) {
            menu.removeItem(itemId)
        }
    }

    internal fun handleActionItemClicked(mode: ActionMode?, item: MenuItem?): Boolean {
        val itemId = item?.itemId ?: return false
        return when (itemId) {
            MENU_ITEM_COPY -> {
                val callback = onCopyRequested
                safeFinish(mode)
                callback?.invoke()
                true
            }
            MENU_ITEM_PASTE -> {
                val callback = onPasteRequested
                safeFinish(mode)
                callback?.invoke()
                true
            }
            MENU_ITEM_CUT -> {
                val callback = onCutRequested
                safeFinish(mode)
                callback?.invoke()
                true
            }
            MENU_ITEM_SELECT_ALL -> {
                val callback = onSelectAllRequested
                callback?.invoke()
                true
            }
            else -> false
        }
    }

    internal fun handleDestroyActionMode(mode: ActionMode?) {
        if (mode != null) {
            finishedModes.add(mode)
            if (actionMode === mode) {
                actionMode = null
            }
        }
        status = TextToolbarStatus.Hidden
        clearCallbacks()
    }

    private fun createCallback(): ActionMode.Callback {
        return object : ActionMode.Callback2() {
            override fun onCreateActionMode(mode: ActionMode?, menu: Menu?): Boolean {
                if (mode == null || menu == null) return false
                updateMenuItems(menu)
                return true
            }

            override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?): Boolean {
                if (mode == null || menu == null) return false
                updateMenuItems(menu)
                return true
            }

            override fun onActionItemClicked(mode: ActionMode?, item: MenuItem?): Boolean {
                return handleActionItemClicked(mode, item)
            }

            override fun onDestroyActionMode(mode: ActionMode?) {
                handleDestroyActionMode(mode)
            }

            override fun onGetContentRect(
                mode: ActionMode?,
                view: View?,
                outRect: android.graphics.Rect?
            ) {
                outRect?.set(
                    contentRect.left.roundToInt(),
                    contentRect.top.roundToInt(),
                    contentRect.right.roundToInt(),
                    contentRect.bottom.roundToInt()
                )
            }
        }
    }

    companion object {
        internal const val MENU_ITEM_COPY = 1
        internal const val MENU_ITEM_PASTE = 2
        internal const val MENU_ITEM_CUT = 3
        internal const val MENU_ITEM_SELECT_ALL = 4

        private const val ORDER_COPY = 1
        private const val ORDER_PASTE = 2
        private const val ORDER_CUT = 3
        private const val ORDER_SELECT_ALL = 4
    }
}

@Composable
fun rememberSafeTextToolbar(): SafeTextToolbar {
    val view = LocalView.current
    val toolbar = remember(view) { SafeTextToolbar(view) }
    DisposableEffect(toolbar) {
        onDispose {
            toolbar.hide()
        }
    }
    return toolbar
}
