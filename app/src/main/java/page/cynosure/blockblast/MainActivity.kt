package page.cynosure.blockblast

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager
import androidx.core.view.WindowCompat

/**
 * The activity itself is intentionally minimal: no XML inflation, no fragments,
 * no ViewModel/LiveData machinery. GameView is set directly as the content view.
 * This avoids the overhead of the Android XML layout inflater and view binding
 * for what is, structurally, a single custom View.
 */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Keep screen on during play; optional, remove if you'd rather let it sleep.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = true
        setContentView(GameView(this))
    }
}