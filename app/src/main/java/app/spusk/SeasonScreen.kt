package app.spusk

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spusk.core.Season
import app.spusk.core.plural
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** All the days of a winter: totals, records and a table. */
@Composable
fun SeasonScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var seasons by remember { mutableStateOf(emptyList<Season>()) }
    var year by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        seasons = withContext(Dispatchers.IO) { Season.all(Sessions.list(context).map { it.stats }) }
        year = seasons.firstOrNull()?.year ?: 0
    }
    BackHandler(onBack = onBack)

    Column(
        Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.back, "Назад", tint = Color.White) }
            Spacer(Modifier.width(4.dp))
            Text("Сезон", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        }
        if (seasons.size > 1) {
            Segments(seasons.map { it.name }, seasons.indexOfFirst { it.year == year }) { year = seasons[it].year }
        }
        seasons.firstOrNull { it.year == year }?.let { season ->
            SeasonTotals(season)
            Records(season)
            NumberTable(seasonTable(season))
            TableNote("Σ — всего за сезон, ⌀ — в среднем за запись. Скорость в км/ч.")
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun SeasonTotals(season: Season) {
    val all = season.totals
    Panel {
        Text("Сезон ${season.name}", color = Gray, fontSize = 15.sp)
        Text(Format.days(season.days), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        StatRow(Icons.flag, Color.White, all.runs.toString(), plural(all.runs, "спуск", "спуска", "спусков"))
        StatRow(Icons.down, VerticalColor, Format.int(all.vertical) + " м", "перепад")
        StatRow(Icons.right, Blue, Format.km(all.distance) + " км", "на спусках")
        StatRow(Icons.turns, TurnsColor, all.turns.toString(), "повороты")
        StatRow(Icons.clock, TimeColor, Format.time(all.movingMs), "на спусках")
    }
}

@Composable
private fun Records(season: Season) {
    Panel {
        Text("Рекорды", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        season.fastest?.let {
            StatRow(Icons.speed, SpeedColor, Format.speed(it.value) + " км/ч", Format.dayMonth(it.at))
        }
        season.biggestDay?.let {
            StatRow(Icons.down, VerticalColor, Format.int(it.value) + " м", "за день, " + Format.dayMonth(it.at))
        }
        season.mostRuns?.let {
            StatRow(Icons.flag, Color.White, Format.runs(it.value.toInt()), "за день, " + Format.dayMonth(it.at))
        }
        season.longestRun?.let {
            StatRow(Icons.right, Blue, Format.km(it.value) + " км", "спуск, " + Format.dayMonth(it.at))
        }
    }
}
