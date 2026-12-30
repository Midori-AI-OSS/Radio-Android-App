package xyz.midoriai.radio

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.fragment.app.FragmentActivity
import xyz.midoriai.radio.ui.MidoriAIRadioApp
import xyz.midoriai.radio.ui.theme.MidoriAIRadioTheme

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            MidoriAIRadioTheme {
                MidoriAIRadioApp()
            }
        }
    }
}
