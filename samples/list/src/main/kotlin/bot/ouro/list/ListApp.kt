package bot.ouro.list

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import bot.ouro.ui.app.OuroApp
import bot.ouro.ui.app.OuroAppScreen
import bot.ouro.ui.hx.OuroTheme
import bot.ouro.ui.hx.systemIncreasedContrast
import bot.ouro.ui.hx.tokens.OuroThemeName

class ListApp : Application() {
    val list by lazy { OuroApp(this, parts = listParts) { ListBrain() } }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            OuroTheme(OuroThemeName.Pearl, dark = isSystemInDarkTheme(), increasedContrast = systemIncreasedContrast()) {
                OuroAppScreen((application as ListApp).list)
            }
        }
    }
}
