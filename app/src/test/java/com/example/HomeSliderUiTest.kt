package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.example.data.model.AppSettings
import com.example.data.model.SliderBanner
import com.example.data.model.SliderImageUrlValidator
import com.example.data.model.Wallet
import com.example.ui.screens.AdminSliderManagementTab
import com.example.ui.screens.HomeScreen
import com.example.ui.theme.MoinBattleTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h860dp-xxhdpi")
class HomeSliderUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun validator_filtersActiveValidHttpsUrlsAndSortsBySortOrder() {
        assertFalse(SliderImageUrlValidator.isValidRemoteImageUrl(""))
        assertFalse(SliderImageUrlValidator.isValidRemoteImageUrl("blob:https://admin.moinbattle.app/abc"))
        assertFalse(SliderImageUrlValidator.isValidRemoteImageUrl("file:///storage/emulated/0/img.jpg"))
        assertFalse(SliderImageUrlValidator.isValidRemoteImageUrl("content://media/external/images/1"))
        assertFalse(SliderImageUrlValidator.isValidRemoteImageUrl("data:image/jpeg;base64,abc"))
        assertTrue(
            SliderImageUrlValidator.isValidRemoteImageUrl(
                "https://firebasestorage.googleapis.com/v0/b/moinbattle.firebasestorage.app/o/sliders%2Fs1%2Fimage?alt=media"
            )
        )

        val mixed = listOf(
            SliderBanner(
                id = "inactive",
                imageUrl = "https://firebasestorage.googleapis.com/v0/b/moinbattle.firebasestorage.app/o/sliders%2F0%2Fimage?alt=media",
                title = "Hidden Draft",
                isActive = false,
                sortOrder = 0
            ),
            SliderBanner(
                id = "invalid_blob",
                imageUrl = "blob:https://admin.moinbattle.app/temp",
                title = "Broken Blob",
                isActive = true,
                sortOrder = 1
            ),
            SliderBanner(
                id = "second",
                imageUrl = "https://firebasestorage.googleapis.com/v0/b/moinbattle.firebasestorage.app/o/sliders%2F2%2Fimage?alt=media",
                title = "Second Banner",
                isActive = true,
                sortOrder = 2
            ),
            SliderBanner(
                id = "first",
                imageUrl = "https://firebasestorage.googleapis.com/v0/b/moinbattle.firebasestorage.app/o/sliders%2F1%2Fimage?alt=media",
                title = "First Banner",
                isActive = true,
                sortOrder = 1
            )
        )

        val filtered = SliderImageUrlValidator.filterActiveForHome(mixed)
        assertEquals(listOf("first", "second"), filtered.map { it.id })

        val resolvedFromGs = SliderImageUrlValidator.resolveStorageHttpUrl(
            "gs://moinbattle.firebasestorage.app/sliders/s99/image"
        )
        assertEquals(
            "https://firebasestorage.googleapis.com/v0/b/moinbattle.firebasestorage.app/o/sliders%2Fs99%2Fimage?alt=media",
            resolvedFromGs
        )
        val resolvedFromPath = SliderImageUrlValidator.resolveStorageHttpUrl("sliders/s100/image")
        assertEquals(
            "https://firebasestorage.googleapis.com/v0/b/moinbattle.firebasestorage.app/o/sliders%2Fs100%2Fimage?alt=media",
            resolvedFromPath
        )
    }

    @Test
    fun homeScreen_hidesSliderGracefullyWhenEmpty_andAppearsRealtimeWhenActivated() {
        var sliders by mutableStateOf<List<SliderBanner>>(emptyList())

        composeRule.setContent {
            MoinBattleTheme {
                HomeScreen(
                    wallet = Wallet(userId = "u1", mainBalance = 100.0),
                    tournaments = emptyList(),
                    registrations = emptyList(),
                    selectedCategory = "All",
                    appSettings = AppSettings(),
                    sliders = sliders,
                    onCategorySelect = {},
                    onAddBalanceClick = {},
                    onWithdrawClick = {},
                    onJoinTournament = { _, _, _, _ -> }
                )
            }
        }

        // Empty state: Home renders without crash and slider section is gracefully hidden
        composeRule.onNodeWithText("MATCH TYPE").assertIsDisplayed()
        composeRule.onNodeWithTag("home_slide_banner").assertDoesNotExist()

        // Realtime update: Admin uploads & activates 2 sliders (with out-of-order sortOrder)
        composeRule.runOnUiThread {
            sliders = listOf(
                SliderBanner(
                    id = "s_two",
                    imageUrl = "https://firebasestorage.googleapis.com/v0/b/moinbattle.firebasestorage.app/o/sliders%2Fs_two%2Fimage?alt=media",
                    title = "Squad Championship",
                    subtitle = "Win ₹5000",
                    isActive = true,
                    sortOrder = 2
                ),
                SliderBanner(
                    id = "s_one",
                    imageUrl = "https://firebasestorage.googleapis.com/v0/b/moinbattle.firebasestorage.app/o/sliders%2Fs_one%2Fimage?alt=media",
                    title = "Booyah Grand Cup",
                    subtitle = "Join Now",
                    isActive = true,
                    sortOrder = 1
                )
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("home_slide_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("home_slide_banner_pager").assertIsDisplayed()
        composeRule.onNodeWithTag("home_slide_banner_indicators").assertIsDisplayed()
        composeRule.onNodeWithText("Booyah Grand Cup").assertIsDisplayed()

        // Realtime deactivation of all sliders gracefully hides banner again without crash
        composeRule.runOnUiThread {
            sliders = sliders.map { it.copy(isActive = false) }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_slide_banner").assertDoesNotExist()
        composeRule.onNodeWithText("MATCH TYPE").assertIsDisplayed()
    }

    @Test
    fun homeSlider_maintainsStrict16To9AspectRatioAcrossDifferentWidths() {
        var containerWidthDp by mutableStateOf(360.dp)
        val activeSlider = listOf(
            SliderBanner(
                id = "ratio_s1",
                imageUrl = "https://firebasestorage.googleapis.com/v0/b/moinbattle.firebasestorage.app/o/sliders%2Fratio_s1%2Fimage?alt=media",
                title = "16:9 Esports Banner",
                subtitle = "Exact 1920x1080 ratio",
                isActive = true,
                sortOrder = 1
            )
        )

        composeRule.setContent {
            MoinBattleTheme {
                Box(modifier = Modifier.width(containerWidthDp)) {
                    HomeScreen(
                        wallet = Wallet(userId = "u1", mainBalance = 50.0),
                        tournaments = emptyList(),
                        registrations = emptyList(),
                        selectedCategory = "All",
                        appSettings = AppSettings(),
                        sliders = activeSlider,
                        onCategorySelect = {},
                        onAddBalanceClick = {},
                        onWithdrawClick = {},
                        onJoinTournament = { _, _, _, _ -> }
                    )
                }
            }
        }

        val widthsToVerify = listOf(320.dp, 360.dp, 411.dp)
        widthsToVerify.forEach { targetWidth ->
            composeRule.runOnUiThread { containerWidthDp = targetWidth }
            composeRule.waitForIdle()
            val bounds = composeRule.onNodeWithTag("home_slide_banner_pager").getUnclippedBoundsInRoot()
            val measuredWidth = (bounds.right - bounds.left).value
            val measuredHeight = (bounds.bottom - bounds.top).value
            val expectedHeight = measuredWidth * 9f / 16f
            assertTrue("Measured width must be > 0 for $targetWidth", measuredWidth > 0f)
            assertTrue(
                "Slider must strictly maintain 16:9 ratio at width=$targetWidth (measured=${measuredWidth}x${measuredHeight}, expectedH=$expectedHeight)",
                abs(measuredHeight - expectedHeight) <= 1.5f
            )
        }
    }

    @Test
    fun adminSliderTab_displaysRecommendedSizeLabelAndUploadedSliders() {
        val sampleSliders = listOf(
            SliderBanner(
                id = "admin_s1",
                imageUrl = "https://firebasestorage.googleapis.com/v0/b/moinbattle.firebasestorage.app/o/sliders%2Fadmin_s1%2Fimage?alt=media",
                title = "Weekly Booyah Blast",
                subtitle = "₹1000 Prize Pool",
                isActive = true,
                sortOrder = 1
            )
        )

        composeRule.setContent {
            MoinBattleTheme {
                AdminSliderManagementTab(
                    sliders = sampleSliders,
                    onUploadAndSaveSlider = { _, _, _, _, _, _, _, _ -> },
                    onToggleSliderActive = {},
                    onDeleteSlider = {}
                )
            }
        }

        composeRule.onNodeWithText("Recommended Size: 1920 × 1080 (16:9)").assertIsDisplayed()
        composeRule.onNodeWithTag("admin_add_slider_button").assertIsDisplayed()
        composeRule.onNodeWithText("Weekly Booyah Blast").assertIsDisplayed()
        composeRule.onNodeWithText("ACTIVE").assertIsDisplayed()
    }
}
