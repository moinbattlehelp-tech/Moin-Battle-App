package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.ui.screens.ProfessionalErrorScreen
import com.example.ui.theme.MoinBattleTheme

/**
 * Isolated crash recovery Activity launched by [com.example.error.GlobalCrashHandler]
 * if an uncaught fatal exception occurs anywhere in the main process.
 *
 * Runs in `:crash_recovery` so even if the main process encounters an unrecoverable
 * runtime failure, the user always sees a clean Dark Gaming Error Screen and can
 * relaunch cleanly without seeing raw code or stack traces.
 */
class CrashRecoveryActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val refId = intent?.getStringExtra(EXTRA_ERROR_REF_ID)?.trim()

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    relaunchMain(navigateHome = true)
                }
            }
        )

        setContent {
            MoinBattleTheme {
                ProfessionalErrorScreen(
                    errorRefId = refId,
                    onTryAgain = { relaunchMain(navigateHome = false) },
                    onGoHome = { relaunchMain(navigateHome = true) }
                )
            }
        }
    }

    private fun relaunchMain(navigateHome: Boolean) {
        val restartIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            if (navigateHome) {
                putExtra("NAVIGATE_TO", "HOME")
            }
        }
        startActivity(restartIntent)
        finish()
    }

    companion object {
        const val EXTRA_ERROR_REF_ID = "extra_error_ref_id"
    }
}
