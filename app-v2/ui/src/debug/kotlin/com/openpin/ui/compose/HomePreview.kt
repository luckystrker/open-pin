package com.openpin.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.List
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openpin.ui.compose.design.BType
import com.openpin.ui.compose.design.BSpacing
import com.openpin.ui.compose.design.LocalBColors
import com.openpin.ui.compose.design.OpenPinTheme

private data class RecordingPreview(
    val time: String,
    val title: String,
    val summary: String,
    val status: String,
    val ready: Boolean,
)

private val previewRecordings = listOf(
    RecordingPreview(
        "12:40",
        "Launch v2",
        "Release Dec 18. Anna brings final mockups.",
        "Ready",
        true,
    ),
    RecordingPreview(
        "16:10",
        "Walk with Anna",
        "Idea: promises become reminders.",
        "Ready",
        true,
    ),
    RecordingPreview(
        "18:30",
        "Day recap",
        "Billing and mockups for tomorrow.",
        "2 recordings",
        false,
    ),
)

@Composable
fun HomePreviewScreen() {
    val colors = LocalBColors.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.paper)
            .statusBarsPadding(),
    ) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item { TopBar() }
            item { TodayHeader() }
            item { OnAirHero() }
            item { RecordingsHeader() }
            items(previewRecordings) { recording ->
                RecordingRow(recording)
            }
            item { MemorySummary() }
            item { AskRow() }
        }
        BottomNav()
    }
}

@Composable
private fun TopBar() {
    val colors = LocalBColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = BSpacing.screen, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text("open-pin", style = BType.title.copy(fontWeight = FontWeight.Bold), color = colors.ink)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(colors.blue, androidx.compose.foundation.shape.CircleShape)
            )
            Spacer(Modifier.width(6.dp))
            Text("Pin connected · 82%", style = BType.caption, color = colors.muted)
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier
                    .border(1.dp, colors.line)
                    .clickable { }
                    .padding(horizontal = 7.dp, vertical = 5.dp)
            ) {
                Text("EN", style = BType.micro, color = colors.ink)
            }
        }
    }
}

@Composable
private fun TodayHeader() {
    val colors = LocalBColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = BSpacing.screen)
            .padding(bottom = 8.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text("Today", style = BType.h1, color = colors.ink)
        Text("Wed, Dec 9", style = BType.caption, color = colors.muted)
    }
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = BSpacing.screen)
            .height(1.dp)
            .background(colors.line)
    )
}

@Composable
private fun OnAirHero() {
    val colors = LocalBColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.red)
            .padding(horizontal = BSpacing.screen, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .background(colors.onRed, androidx.compose.foundation.shape.CircleShape)
                )
                Spacer(Modifier.width(6.dp))
                Text("ON AIR", style = BType.micro.copy(fontWeight = FontWeight.SemiBold), color = colors.onRed)
            }
            Text("pin is recording", style = BType.micro, color = colors.onRed)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "04:12",
            style = BType.display.copy(fontSize = 70.sp, lineHeight = 54.sp, letterSpacing = (-5).sp),
            color = colors.onRed,
        )
        Text("Walk with Anna", style = BType.title.copy(fontSize = 16.sp), color = colors.onRed)
        Spacer(Modifier.height(2.dp))
        Text(
            "Stop on the pin. The app can't start the mic.",
            style = BType.caption,
            color = colors.onRed,
        )
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.Bottom,
        ) {
            val bars = listOf(7, 16, 24, 11, 20, 8, 18, 13, 26, 10, 15, 6)
            bars.forEachIndexed { index, height ->
                Box(
                    Modifier
                        .padding(start = if (index == 0) 0.dp else 2.dp)
                        .width(3.dp)
                        .height(height.dp)
                        .background(colors.onRed)
                )
            }
        }
    }
}

@Composable
private fun RecordingsHeader() {
    val colors = LocalBColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = BSpacing.screen, end = BSpacing.screen, top = 20.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom,
    ) {
        Text("Recordings", style = BType.title.copy(fontSize = 15.sp), color = colors.ink)
        Text("View all", style = BType.caption, color = colors.blue)
    }
}

@Composable
private fun RecordingRow(recording: RecordingPreview) {
    val colors = LocalBColors.current
    Column(Modifier.padding(horizontal = BSpacing.screen)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { }
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                recording.time,
                style = BType.time,
                color = colors.muted,
                modifier = Modifier.width(42.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(recording.title, style = BType.title, color = colors.ink)
                Spacer(Modifier.height(3.dp))
                Text(recording.summary, style = BType.caption.copy(fontSize = 10.sp, lineHeight = 14.sp), color = colors.muted)
            }
            Spacer(Modifier.width(8.dp))
            Text(
                recording.status,
                style = BType.micro,
                color = if (recording.ready) colors.blue else colors.muted,
            )
        }
    }
}

@Composable
private fun MemorySummary() {
    val colors = LocalBColors.current
    Column(Modifier.padding(horizontal = BSpacing.screen)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 20.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Text("Your memory", style = BType.title.copy(fontSize = 15.sp), color = colors.ink)
            Text("Review", style = BType.caption, color = colors.blue)
        }
        Column(
            Modifier
                .fillMaxWidth()
                .border(1.dp, colors.ink)
                .padding(11.dp)
        ) {
            Text("5 tasks · 2 promises", style = BType.title.copy(fontSize = 13.sp), color = colors.ink)
            Spacer(Modifier.height(4.dp))
            Text("Anna owes final mockups by Friday.", style = BType.caption.copy(fontSize = 10.sp, lineHeight = 14.sp), color = colors.muted)
        }
    }
}

@Composable
private fun AskRow() {
    val colors = LocalBColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = BSpacing.screen, vertical = 18.dp)
            .border(1.dp, colors.line)
            .clickable { }
            .padding(horizontal = 10.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Search, contentDescription = null, tint = colors.ink, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text("Ask your archive", style = BType.small, color = colors.muted, modifier = Modifier.weight(1f))
        Icon(Icons.Outlined.KeyboardArrowRight, contentDescription = null, tint = colors.muted, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun BottomNav() {
    val colors = LocalBColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.paper)
            .navigationBarsPadding()
            .height(78.dp)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        NavItem("Home", Icons.Outlined.Home, true)
        NavItem("Recordings", Icons.Outlined.List, false)
        NavItem("Memory", Icons.Outlined.Star, false)
        NavItem("Pin", Icons.Outlined.Settings, false)
    }
}

@Composable
private fun RowScope.NavItem(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, active: Boolean) {
    val colors = LocalBColors.current
    Column(
        modifier = Modifier
            .weight(1f)
            .clickable { }
            .padding(vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = if (active) colors.red else colors.muted,
            modifier = Modifier.size(20.dp).alpha(if (active) 1f else .6f),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            label,
            style = BType.micro.copy(fontSize = 8.sp),
            color = if (active) colors.red else colors.muted,
            modifier = Modifier.alpha(if (active) 1f else .6f),
        )
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun HomePreview() {
    OpenPinTheme(darkTheme = false) {
        HomePreviewScreen()
    }
}
