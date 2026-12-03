package com.example.netstress

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NetStressUiRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `bottom navigation switches across core tabs`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_scan").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_router").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Router Lab").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_self_stress").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Device Self-Stress").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_history").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Test History").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_settings").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Safety & Settings").assertIsDisplayed()
    }

    @Test
    fun `manual target dialog blocks public IP and allows private IP into device lab with safety gate`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("add_private_ip_button").performClick()
        composeRule.waitForIdle()

        // Public IP must be rejected
        composeRule.onNodeWithTag("manual_ip_input").performTextInput("8.8.8.8")
        composeRule.onNodeWithTag("confirm_manual_ip_button").performClick()
        composeRule.waitUntil(3000) {
            composeRule.onAllNodesWithTag("manual_ip_error").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("manual_ip_error").assertIsDisplayed()

        // Close and reopen to enter a valid private IP
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("add_private_ip_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("manual_ip_input").performTextInput("192.168.1.77")
        composeRule.onNodeWithTag("confirm_manual_ip_button").performClick()
        composeRule.waitForIdle()

        // Scroll LazyColumn to newly added device card and open Device Detail screen
        composeRule.onNodeWithTag("scan_lazy_list")
            .performScrollToNode(hasTestTag("device_card_192.168.1.77"))
        composeRule.onNodeWithTag("device_card_192.168.1.77").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Target IP: 192.168.1.77").assertIsDisplayed()

        // On default Cellular Robolectric network, Flood Ping must be disabled
        composeRule.onNodeWithTag("test_tab_flood_ping").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("start_flood_ping_button").performScrollTo().assertIsNotEnabled()

        // Switch simulated active network to Wi-Fi and re-enter Device Detail
        val wifiCaps = ShadowNetworkCapabilities.newInstance()
        Shadows.shadowOf(wifiCaps).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        Shadows.shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, wifiCaps)

        composeRule.onNodeWithTag("device_back_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("device_card_192.168.1.77").performClick()
        composeRule.waitForIdle()

        // Trigger Flood Ping on Wi-Fi -> must prompt session ownership confirmation, then high traffic warning
        composeRule.onNodeWithTag("test_tab_flood_ping").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("start_flood_ping_button").performScrollTo().performClick()

        composeRule.waitUntil(3000) {
            composeRule.onAllNodesWithTag("ownership_confirm_button").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Only test devices and networks you own or are authorized to test. Continue?")
            .assertExists()
        composeRule.onNodeWithTag("ownership_confirm_button").performClick()

        composeRule.waitUntil(3000) {
            composeRule.onAllNodesWithTag("flood_warning_confirm_button").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("High Traffic Warning: Flood Ping").assertExists()
    }
}
