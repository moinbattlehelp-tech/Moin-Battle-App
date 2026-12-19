package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.repository.TournamentRepository
import com.example.ui.viewmodel.MainViewModel
import com.example.ui.viewmodel.SupportChatViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("Moin Battle", appName)
  }

  @Test
  fun `verify TournamentRepository initialization`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repo = TournamentRepository(context)
    assertNotNull(repo)
  }

  @Test
  fun `launch MainActivity`() {
    val controller = Robolectric.buildActivity(MainActivity::class.java).create()
    try {
      val activity = controller.get()
      assertNotNull(activity)
    } finally {
      controller.destroy()
    }
  }

  @Test
  fun `verify MoinBattleApplication initializes`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    assertNotNull(context)
  }

  @Test
  fun `verify AppStartupState states`() {
    val loading = com.example.ui.viewmodel.AppStartupState.Loading("Initializing...")
    assertEquals("Initializing...", loading.stage)
    val noInternet = com.example.ui.viewmodel.AppStartupState.NoInternet
    assertNotNull(noInternet)
    val serverError = com.example.ui.viewmodel.AppStartupState.ServerError("Server timeout")
    assertEquals("Server timeout", serverError.message)
    val ready = com.example.ui.viewmodel.AppStartupState.Ready
    assertNotNull(ready)
  }
}
