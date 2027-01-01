package com.ultron.phone

import android.graphics.Color
import android.os.Bundle
import android.view.View
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

class MainActivity : TauriActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    // Ultron is always dark: light status and navigation icons, whatever the phone's theme.
    enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
    super.onCreate(savedInstanceState)
    // Edge to edge, Android no longer makes room for the keyboard: lift Ultron above it.
    ViewCompat.setOnApplyWindowInsetsListener(findViewById<View>(android.R.id.content)) { view, insets ->
      view.setPadding(0, 0, 0, insets.getInsets(WindowInsetsCompat.Type.ime()).bottom)
      insets
    }
  }

  // "Hey Ultron" (WakeService.kt) listens only while the app is not on screen: the app has its own ears.
  override fun onResume() {
    super.onResume()
    WakeService.appVisible = true
    WakeService.pause()
  }

  override fun onPause() {
    super.onPause()
    WakeService.appVisible = false
    WakeService.resume()
  }
}
