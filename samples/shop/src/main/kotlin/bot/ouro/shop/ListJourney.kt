// The screen of core's list journey (vendor/core/journeys/list.journey.json), which web and every Ouro UI kit draw and
// read the same way. SameScreenTest reads this one on CI's emulator.
package bot.ouro.shop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import bot.ouro.ui.hx.OuroButton
import bot.ouro.ui.hx.OuroItem
import bot.ouro.ui.hx.OuroItemGroup
import bot.ouro.ui.hx.OuroPageHeader

@Composable
fun ListJourney() {
    val recipes = remember { mutableStateListOf<Pair<String, String?>>("Braised short ribs" to "3 hours", "Lemon orzo" to "25 minutes", "Miso soup" to "15 minutes") }
    Column(
        Modifier.testTag("journey").size(390.dp, 600.dp).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        OuroPageHeader("Recipes", actions = { OuroButton("New recipe", onPress = { recipes += "Untitled recipe" to null }) })
        OuroItemGroup("This week") {
            for ((title, description) in recipes) item { OuroItem(title, description = description, onPress = {}) }
        }
    }
}
