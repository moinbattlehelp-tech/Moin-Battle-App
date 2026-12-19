package com.example.ads

import android.app.Activity
import android.content.Context
import android.util.Log
import com.example.R
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

object AdMobConfig {
    const val REAL_ADMOB_APP_ID = "ca-app-pub-1744134325934819~9124231766"
    const val REAL_INTERSTITIAL_AD_UNIT_ID = "ca-app-pub-1744134325934819/3098326574"

    private const val SAMPLE_PUBLISHER_HALF_ID = 1970128049971272L

    fun isSampleAdUnitId(adUnitId: String): Boolean {
        val publisherId = adUnitId.trim()
            .removePrefix("ca-app-pub-")
            .substringBefore('/')
            .substringBefore('~')
            .toLongOrNull()
        return publisherId != null && publisherId == SAMPLE_PUBLISHER_HALF_ID * 2L
    }

    fun resolveInterstitialAdUnitId(context: Context): String {
        return try {
            val fromRes = context.getString(R.string.moin_battle_interstitial_ad_unit_id).trim()
            if (fromRes == REAL_INTERSTITIAL_AD_UNIT_ID) fromRes else REAL_INTERSTITIAL_AD_UNIT_ID
        } catch (_: Throwable) {
            REAL_INTERSTITIAL_AD_UNIT_ID
        }
    }
}

enum class AdLoadingStage {
    IDLE,
    LOADING,
    SHOWING
}

/**
 * Process-wide single-initialization guard for Google Mobile Ads SDK.
 * Ensures MobileAds.initialize(...) is invoked strictly once across the entire application lifecycle.
 */
object AdMobSdkInitializer {
    private val initialized = AtomicBoolean(false)
    private val initScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + Dispatchers.IO
    )

    fun initializeOnce(context: Context) {
        val appContext = context.applicationContext
        if (initialized.compareAndSet(false, true)) {
            initScope.launch {
                try {
                    MobileAds.initialize(appContext) { status ->
                        Log.i("MOIN_ADMOB", "MobileAds initialized once: ${status.adapterStatusMap.keys}")
                    }
                } catch (t: Throwable) {
                    initialized.set(false)
                    Log.w("MOIN_ADMOB", "MobileAds init skipped/deferred: ${t.message}")
                }
            }
        }
    }

    internal fun isInitialized(): Boolean = initialized.get()
}

/**
 * Result of attempting to load and display a single REAL AdMob Interstitial Ad.
 * [Completed] is ONLY emitted when the SDK's onAdShowedFullScreenContent() AND
 * onAdDismissedFullScreenContent() callbacks both fire legitimately.
 */
sealed class InterstitialAdShowResult {
    object Completed : InterstitialAdShowResult()
    data class FailedToLoad(
        val message: String = "Ad is currently unavailable. Please try again in a moment.",
        val errorCode: Int = -1
    ) : InterstitialAdShowResult()
    data class FailedToShow(
        val message: String = "Could not display the ad. Please try again.",
        val errorCode: Int = -1
    ) : InterstitialAdShowResult()
    data class ClosedUnexpectedly(
        val message: String = "Ad did not complete properly. Please retry to join the free match."
    ) : InterstitialAdShowResult()
}

enum class FreeMatchAdJoinPhase {
    IDLE,
    LOADING_AD_1,
    SHOWING_AD_1,
    AD_1_COMPLETED_50,
    LOADING_AD_2,
    SHOWING_AD_2,
    AD_2_COMPLETED_100,
    JOINING_MATCH,
    FAILED
}

data class FreeMatchAdJoinState(
    val tournamentId: String = "",
    val phase: FreeMatchAdJoinPhase = FreeMatchAdJoinPhase.IDLE,
    val progressPercent: Int = 0,
    val statusLabel: String = "",
    val errorMessage: String? = null,
    val retrySlot: Int = 1,
    val retryIngameName: String = "",
    val retryTeamMembers: String = ""
) {
    val isRunning: Boolean
        get() = phase == FreeMatchAdJoinPhase.LOADING_AD_1 ||
            phase == FreeMatchAdJoinPhase.SHOWING_AD_1 ||
            phase == FreeMatchAdJoinPhase.AD_1_COMPLETED_50 ||
            phase == FreeMatchAdJoinPhase.LOADING_AD_2 ||
            phase == FreeMatchAdJoinPhase.SHOWING_AD_2 ||
            phase == FreeMatchAdJoinPhase.AD_2_COMPLETED_100 ||
            phase == FreeMatchAdJoinPhase.JOINING_MATCH
}

interface InterstitialAdController {
    fun preload(context: Context)
    fun hasLoadedAd(): Boolean
    suspend fun showInterstitialAd(
        activity: Activity?,
        onStageChange: (AdLoadingStage) -> Unit = {}
    ): InterstitialAdShowResult
    fun clear()
}

/**
 * Lifecycle-safe production AdMob Interstitial controller for MOIN BATTLE Free Match joins.
 *
 * - Strictly uses the REAL production Interstitial Ad Unit ID:
 *   ca-app-pub-1744134325934819/3098326574
 * - Loads ads using applicationContext to prevent Activity/Context leaks.
 * - Reuses an already-loaded interstitial without unnecessary reloads.
 * - Guards against crashes, invalid Activities, load timeouts, and fake completions.
 */
class AdMobInterstitialAdController(
    private val loadTimeoutMs: Long = DEFAULT_LOAD_TIMEOUT_MS
) : InterstitialAdController {

    private val lock = Any()
    @Volatile
    private var cachedAd: InterstitialAd? = null
    private val isPreloading = AtomicBoolean(false)

    override fun hasLoadedAd(): Boolean = synchronized(lock) { cachedAd != null }

    override fun preload(context: Context) {
        val appContext = context.applicationContext
        AdMobSdkInitializer.initializeOnce(appContext)
        synchronized(lock) {
            if (cachedAd != null) {
                return
            }
        }
        if (!isPreloading.compareAndSet(false, true)) {
            return
        }
        try {
            val adUnitId = AdMobConfig.resolveInterstitialAdUnitId(appContext)
            val request = AdRequest.Builder().build()
            InterstitialAd.load(
                appContext,
                adUnitId,
                request,
                object : InterstitialAdLoadCallback() {
                    override fun onAdLoaded(interstitialAd: InterstitialAd) {
                        synchronized(lock) {
                            cachedAd = interstitialAd
                        }
                        isPreloading.set(false)
                        Log.i("MOIN_ADMOB", "Production InterstitialAd preloaded successfully.")
                    }

                    override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                        isPreloading.set(false)
                        Log.w(
                            "MOIN_ADMOB",
                            "Production InterstitialAd preload failed (${loadAdError.code}): ${loadAdError.message}"
                        )
                    }
                }
            )
        } catch (t: Throwable) {
            isPreloading.set(false)
            Log.w("MOIN_ADMOB", "InterstitialAd preload exception protected: ${t.message}")
        }
    }

    override suspend fun showInterstitialAd(
        activity: Activity?,
        onStageChange: (AdLoadingStage) -> Unit
    ): InterstitialAdShowResult {
        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            onStageChange(AdLoadingStage.IDLE)
            return InterstitialAdShowResult.FailedToShow(
                message = "Unable to display ad right now. Please return to the app and retry."
            )
        }

        val appContext = activity.applicationContext
        AdMobSdkInitializer.initializeOnce(appContext)

        // 1. Reuse already-loaded InterstitialAd if available (avoid unnecessary reload)
        val preloaded = synchronized(lock) {
            val ad = cachedAd
            cachedAd = null
            ad
        }

        val adToShow: InterstitialAd = if (preloaded != null) {
            preloaded
        } else {
            onStageChange(AdLoadingStage.LOADING)
            val adUnitId = AdMobConfig.resolveInterstitialAdUnitId(appContext)
            val loadResult = withTimeoutOrNull(loadTimeoutMs) {
                loadFreshInterstitial(appContext, adUnitId)
            }
            when (loadResult) {
                is LoadOutcome.Success -> loadResult.ad
                is LoadOutcome.Failure -> {
                    onStageChange(AdLoadingStage.IDLE)
                    return InterstitialAdShowResult.FailedToLoad(
                        message = "Ad is currently unavailable. Please try again in a moment.",
                        errorCode = loadResult.errorCode
                    )
                }
                null -> {
                    onStageChange(AdLoadingStage.IDLE)
                    return InterstitialAdShowResult.FailedToLoad(
                        message = "Ad took too long to load. Please check your connection and retry."
                    )
                }
            }
        }

        if (activity.isFinishing || activity.isDestroyed) {
            onStageChange(AdLoadingStage.IDLE)
            return InterstitialAdShowResult.FailedToShow(
                message = "Unable to display ad right now. Please retry."
            )
        }

        // 2. Display on Main thread and await actual AdMob FullScreenContentCallback dismissal
        return withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine { cont ->
                val resumed = AtomicBoolean(false)
                var adWasShown = false

                fun finish(result: InterstitialAdShowResult) {
                    if (resumed.compareAndSet(false, true)) {
                        adToShow.fullScreenContentCallback = null
                        onStageChange(AdLoadingStage.IDLE)
                        if (cont.isActive) {
                            cont.resume(result)
                        }
                    }
                }

                cont.invokeOnCancellation {
                    adToShow.fullScreenContentCallback = null
                }

                try {
                    if (activity.isFinishing || activity.isDestroyed) {
                        finish(
                            InterstitialAdShowResult.FailedToShow(
                                message = "Unable to display ad right now. Please retry."
                            )
                        )
                        return@suspendCancellableCoroutine
                    }

                    onStageChange(AdLoadingStage.SHOWING)
                    adToShow.fullScreenContentCallback = object : FullScreenContentCallback() {
                        override fun onAdShowedFullScreenContent() {
                            adWasShown = true
                            Log.i("MOIN_ADMOB", "Production InterstitialAd showed full screen.")
                        }

                        override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                            Log.w(
                                "MOIN_ADMOB",
                                "Production InterstitialAd failed to show (${adError.code}): ${adError.message}"
                            )
                            finish(
                                InterstitialAdShowResult.FailedToShow(
                                    message = "Ad could not be displayed. Please retry.",
                                    errorCode = adError.code
                                )
                            )
                        }

                        override fun onAdDismissedFullScreenContent() {
                            Log.i("MOIN_ADMOB", "Production InterstitialAd dismissed (shown=$adWasShown).")
                            if (adWasShown) {
                                finish(InterstitialAdShowResult.Completed)
                            } else {
                                finish(
                                    InterstitialAdShowResult.ClosedUnexpectedly(
                                        message = "Ad closed before displaying completely. Please retry."
                                    )
                                )
                            }
                        }
                    }

                    adToShow.show(activity)
                } catch (t: Throwable) {
                    Log.e("MOIN_ADMOB", "InterstitialAd show exception: ${t.message}", t)
                    finish(
                        InterstitialAdShowResult.FailedToShow(
                            message = "Ad could not be displayed right now. Please retry."
                        )
                    )
                }
            }
        }
    }

    private sealed class LoadOutcome {
        data class Success(val ad: InterstitialAd) : LoadOutcome()
        data class Failure(val errorCode: Int, val message: String) : LoadOutcome()
    }

    private suspend fun loadFreshInterstitial(
        appContext: Context,
        adUnitId: String
    ): LoadOutcome = withContext(Dispatchers.Main.immediate) {
        suspendCancellableCoroutine { cont ->
            val resumed = AtomicBoolean(false)
            fun finish(outcome: LoadOutcome) {
                if (resumed.compareAndSet(false, true) && cont.isActive) {
                    cont.resume(outcome)
                }
            }

            try {
                val request = AdRequest.Builder().build()
                InterstitialAd.load(
                    appContext,
                    adUnitId,
                    request,
                    object : InterstitialAdLoadCallback() {
                        override fun onAdLoaded(interstitialAd: InterstitialAd) {
                            if (resumed.get()) {
                                // Timed out or cancelled before load finished — keep cached for next join
                                synchronized(lock) {
                                    if (cachedAd == null) {
                                        cachedAd = interstitialAd
                                    }
                                }
                                return
                            }
                            Log.i("MOIN_ADMOB", "Production InterstitialAd loaded for Free Match join.")
                            finish(LoadOutcome.Success(interstitialAd))
                        }

                        override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                            Log.w(
                                "MOIN_ADMOB",
                                "Production InterstitialAd failed to load (${loadAdError.code}): ${loadAdError.message}"
                            )
                            finish(LoadOutcome.Failure(loadAdError.code, loadAdError.message))
                        }
                    }
                )
            } catch (t: Throwable) {
                Log.e("MOIN_ADMOB", "InterstitialAd load exception: ${t.message}", t)
                finish(LoadOutcome.Failure(-1, t.message ?: "Load exception"))
            }
        }
    }

    override fun clear() {
        synchronized(lock) {
            cachedAd?.fullScreenContentCallback = null
            cachedAd = null
        }
        isPreloading.set(false)
    }

    companion object {
        const val DEFAULT_LOAD_TIMEOUT_MS = 20_000L
    }
}
