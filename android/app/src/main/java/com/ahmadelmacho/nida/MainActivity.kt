package com.ahmadelmacho.nida

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ahmadelmacho.nida.service.AdhanAudioService
import com.ahmadelmacho.nida.ui.NidaApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val viewModel: NidaViewModel = viewModel()
            NidaApp(controller = viewModel)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val isVolumeKey = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
                event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
                event.keyCode == KeyEvent.KEYCODE_VOLUME_MUTE
            val active = AdhanAudioService.state.value
            if (isVolumeKey && active.isPlaying && active.prayerId != null) {
                AdhanAudioService.stop(this)
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }
}
