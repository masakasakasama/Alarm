package com.galaxyalarm.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.galaxyalarm.R
import com.galaxyalarm.ui.alarms.AlarmsScreen
import com.galaxyalarm.ui.clock.StopwatchScreen
import com.galaxyalarm.ui.clock.TimerScreen
import com.galaxyalarm.ui.clock.WorldClockCard
import com.galaxyalarm.ui.edit.EditAlarmScreen
import com.galaxyalarm.ui.groups.GroupsScreen
import com.galaxyalarm.ui.log.EventLogScreen
import com.galaxyalarm.ui.reliability.ReliabilityScreen
import com.galaxyalarm.ui.settings.SettingsScreen
import com.galaxyalarm.ui.theme.Accent
import com.galaxyalarm.ui.theme.AccentDim
import com.galaxyalarm.ui.theme.ClockTabIcon
import com.galaxyalarm.ui.theme.OnSurfaceDim
import com.galaxyalarm.ui.theme.Surface1

private data class Tab(val route: String, val label: String, @DrawableRes val icon: Int)

// 時計と信頼性は設定画面から開く。
private val tabs = listOf(
    Tab("alarms", "アラーム", R.drawable.lumen_alarm),
    Tab("groups", "グループ", R.drawable.lumen_folder),
    Tab("timer", "タイマー", R.drawable.lumen_timer),
    Tab("stopwatch", "ストップウォッチ", R.drawable.lumen_stopwatch),
    Tab("settings", "設定", R.drawable.lumen_gear),
)

@Composable
fun AppNavigation(editAlarmRequest: Long? = null) {
    val navController = rememberNavController()
    val mainVm: MainViewModel = viewModel()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route ?: "alarms"
    val selectedRoute = when {
        currentRoute.startsWith("alarms") -> "alarms"
        currentRoute.startsWith("edit") -> "alarms"
        currentRoute == "log" -> "settings"
        currentRoute == "reliability" -> "settings"
        currentRoute == "world_clock" -> "settings"
        else -> currentRoute
    }

    LaunchedEffect(editAlarmRequest) {
        editAlarmRequest?.let { id ->
            navController.navigate("edit/$id") {
                launchSingleTop = true
            }
        }
    }

    Scaffold(
        bottomBar = {
            NavigationBar(containerColor = Surface1, tonalElevation = 0.dp) {
                tabs.forEach { tab ->
                    NavigationBarItem(
                        selected = selectedRoute == tab.route,
                        onClick = {
                            navController.navigate(tab.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = false
                                }
                                launchSingleTop = true
                                restoreState = false
                            }
                        },
                        colors = NavigationBarItemDefaults.colors(
                            indicatorColor = AccentDim.copy(alpha = .50f),
                            selectedTextColor = Accent,
                            unselectedTextColor = OnSurfaceDim,
                        ),
                        icon = { ClockTabIcon(tab.icon, tab.label, selectedRoute == tab.route) },
                        label = {
                            val isLong = tab.route == "stopwatch"
                            val slot = LocalConfiguration.current.screenWidthDp / tabs.size
                            val room = slot / LocalDensity.current.fontScale
                            // Use the whole tab, not the narrower selection capsule. Wrap
                            // at a word boundary under enlarged type, never one trailing kana.
                            Text(
                                if (isLong && room < 72f) "ストップ\nウォッチ" else tab.label,
                                modifier = Modifier.wrapContentWidth(unbounded = true).widthIn(max = (slot - 2).dp),
                                fontSize = if (isLong && room >= 72f) 9.5.sp else 11.sp,
                                letterSpacing = if (isLong) (-.55).sp else 0.sp,
                                textAlign = TextAlign.Center,
                            )
                        }
                    )
                }
            }
        }
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = "alarms",
            modifier = Modifier.padding(padding)
        ) {
            composable("alarms") {
                AlarmsScreen(
                    vm = mainVm,
                    onAddAlarm = { navController.navigate("edit/0") },
                    onEditAlarm = { id -> navController.navigate("edit/$id") },
                    onDuplicateAlarm = { id -> navController.navigate("edit/copy/$id") },
                    onOpenGroup = { id -> navController.navigate("alarms/group/$id") }
                )
            }
            composable("alarms/group/{groupId}") { entry ->
                val groupId = entry.arguments?.getString("groupId")?.toLongOrNull() ?: 0L
                AlarmsScreen(
                    vm = mainVm,
                    groupId = groupId,
                    // グループ詳細からの追加は、そのグループを初期所属にする。
                    onAddAlarm = { navController.navigate("edit/0/$groupId") },
                    onEditAlarm = { id -> navController.navigate("edit/$id") },
                    onDuplicateAlarm = { id -> navController.navigate("edit/copy/$id") },
                    onOpenGroup = { id -> navController.navigate("alarms/group/$id") }
                )
            }
            composable("groups") {
                GroupsScreen(
                    vm = mainVm,
                    onOpenGroup = { id -> navController.navigate("alarms/group/$id") }
                )
            }
            composable("timer") { TimerScreen() }
            composable("stopwatch") { StopwatchScreen() }
            composable("settings") {
                SettingsScreen(
                    vm = mainVm,
                    onOpenLog = { navController.navigate("log") },
                    onOpenReliability = { navController.navigate("reliability") },
                    onOpenWorldClock = { navController.navigate("world_clock") }
                )
            }
            composable("world_clock") {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    TextButton(onClick = { navController.popBackStack() }) { Text("戻る") }
                    WorldClockCard()
                }
            }
            composable("reliability") {
                ReliabilityScreen(mainVm, onOpenLog = { navController.navigate("log") })
            }
            composable("log") { EventLogScreen(mainVm, onBack = { navController.popBackStack() }) }
            composable("edit/{alarmId}") { entry ->
                val id = entry.arguments?.getString("alarmId")?.toLongOrNull() ?: 0L
                EditAlarmScreen(
                    alarmId = id,
                    onDone = { navController.popBackStack() },
                    onOpenExisting = { existingId -> navController.navigate("edit/$existingId") },
                )
            }
            composable("edit/copy/{alarmId}") { entry ->
                val id = entry.arguments?.getString("alarmId")?.toLongOrNull() ?: 0L
                EditAlarmScreen(
                    alarmId = id,
                    duplicate = true,
                    onDone = { navController.popBackStack() },
                    onOpenExisting = { existingId -> navController.navigate("edit/$existingId") },
                )
            }
            composable("edit/{alarmId}/{groupId}") { entry ->
                val id = entry.arguments?.getString("alarmId")?.toLongOrNull() ?: 0L
                val gid = entry.arguments?.getString("groupId")?.toLongOrNull() ?: 0L
                EditAlarmScreen(
                    alarmId = id,
                    groupId = gid,
                    onDone = { navController.popBackStack() },
                    onOpenExisting = { existingId -> navController.navigate("edit/$existingId") },
                )
            }
        }
    }
}
