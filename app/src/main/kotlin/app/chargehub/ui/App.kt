@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package app.chargehub.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.WideNavigationRail
import androidx.compose.material3.WideNavigationRailDefaults
import androidx.compose.material3.WideNavigationRailItem
import androidx.compose.material3.WideNavigationRailItemDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.chargehub.BuildConfig
import app.chargehub.Hub
import app.chargehub.HubService
import app.chargehub.R
import app.chargehub.Updates
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private enum class Tab(val title: String, val icon: Int, val selected: Int, val liquid: Int) {
    DEVICES("Devices", R.drawable.ic_bolt, R.drawable.ic_bolt_fill, 0),
    HISTORY("History", R.drawable.ic_bar_chart, R.drawable.ic_bar_chart_fill, 1),
    AUTOMATION("Automation", R.drawable.ic_schedule, R.drawable.ic_schedule_fill, 3),
    LAB("Lab", R.drawable.ic_science, R.drawable.ic_flask, 2),
}

private val PERMISSIONS = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)

/** The screens of the app. It opens the device at address [asked], and then calls [onOpened]. */
@Composable
fun App(hub: Hub, asked: String?, onOpened: () -> Unit) {
    val context = LocalContext.current
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted[Manifest.permission.BLUETOOTH_CONNECT] == true) hub.reconnect()
        HubService.update(context)
    }
    LaunchedEffect(Unit) {
        val missing = PERMISSIONS.filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) permissions.launch(missing.toTypedArray())
    }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { hub.messages.collect { snackbar.showSnackbar(it) } }
    val docks = LocalDocks.current

    var tab by rememberSaveable { mutableStateOf(Tab.DEVICES) }
    // The screens on top of the tab, as "name" or "name:argument".
    var stack by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    val open: (String) -> Unit = { stack = ArrayList(stack + it) }
    val back: () -> Unit = { stack = ArrayList(stack.dropLast(1)) }
    LaunchedEffect(asked) {
        if (asked == null) return@LaunchedEffect
        // The owner can remove a device while its widget still shows it.
        if (hub.devices.value.any { it.address == asked }) {
            tab = Tab.DEVICES
            stack = arrayListOf("device:$asked")
        }
        onOpened()
    }
    var news by rememberSaveable { mutableStateOf(Updates.news(context)) }
    news?.let { NewsSheet(BuildConfig.VERSION_NAME, it, "Close", { news = null }) }
    val place = tab to stack.toList()
    val moving = remember { SeekableTransitionState(place) }
    val transition = rememberTransition(moving, "screen")
    var swiping by remember { mutableStateOf(false) }
    LaunchedEffect(place, swiping) {
        if (swiping) return@LaunchedEffect
        if (moving.currentState != place) return@LaunchedEffect moving.animateTo(place)
        // The owner took the back gesture back, so the screens return to their places.
        animate(moving.fraction, 0f, animationSpec = tween(150)) { part, _ -> launch { if (part > 0) moving.seekTo(part) else moving.snapTo(place) } }
    }
    // The screen below shows up under the finger while the back gesture runs.
    PredictiveBackHandler(stack.isNotEmpty() || tab != Tab.DEVICES) { progress ->
        val below = if (stack.isNotEmpty()) tab to stack.dropLast(1) else Tab.DEVICES to stack.toList()
        try {
            progress.collect {
                swiping = true
                moving.seekTo(it.progress, below)
            }
            if (stack.isNotEmpty()) back() else tab = Tab.DEVICES
        } finally {
            swiping = false
        }
    }

    val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val lying = lying
    // The bar leaves together with the tab, and the tab keeps its room until it is gone.
    var bar by remember { mutableStateOf(0.dp) }
    Row(Modifier.background(pageColor)) {
        if (lying) transition.AnimatedVisibility({ it.second.isEmpty() }, enter = expandHorizontally() + fadeIn(effects), exit = shrinkHorizontally() + fadeOut(effects)) {
            NavigationRail(tab) { tab = it }
        }
        Scaffold(
            bottomBar = {
                if (!lying) transition.AnimatedVisibility({ it.second.isEmpty() }, enter = slideInVertically(spatial) { it }, exit = slideOutVertically(spatial) { it }) {
                    TabBar(tab) { tab = it }
                }
            },
            // The messages stand over the buttons at the foot of a page. A page without buttons and tabs ends at the gesture bar.
            snackbarHost = {
                val foot = docks.values.maxOrNull()
                val room = if (foot != null) Modifier.padding(bottom = with(LocalDensity.current) { foot.toDp() }) else if (lying || stack.isNotEmpty()) Modifier.navigationBarsPadding() else Modifier
                Messages(snackbar, room)
            },
            containerColor = pageColor,
            // Each screen handles the insets at its own edges.
            contentWindowInsets = WindowInsets(0),
        ) { padding ->
            bar = maxOf(bar, padding.calculateBottomPadding())
            val holder = rememberSaveableStateHolder()
            SharedTransitionLayout {
                transition.AnimatedContent(
                    transitionSpec = {
                        val depth = targetState.second.size.compareTo(initialState.second.size)
                        (slideInHorizontally(spatial) { it / 8 * depth } + fadeIn(effects)) togetherWith
                            (slideOutHorizontally(spatial) { -it / 8 * depth } + fadeOut(effects))
                    },
                ) { (t, screens) ->
                    val room = PaddingValues(bottom = if (screens.isEmpty() && !lying) bar else 0.dp)
                    // The rail stands next to the camera, so the tab does not need to.
                    val beside = if (lying && screens.isEmpty()) WindowInsets.displayCutout.only(WindowInsetsSides.Start) else WindowInsets(0)
                    Box(Modifier.fillMaxSize().fadesOut(pageColor, room.calculateBottomPadding()).consumeWindowInsets(room).consumeWindowInsets(beside).imePadding()) {
                        val key = screens.lastOrNull() ?: t.name
                        // Keeps the scroll position of a list while a screen on top of it is open.
                        holder.SaveableStateProvider(key) {
                            CompositionLocalProvider(LocalFlight provides Flight(this@SharedTransitionLayout, this@AnimatedContent), LocalSnackbar provides snackbar, LocalFoot provides room.calculateBottomPadding()) {
                                // A page still takes taps while it leaves. The second one must not close or open another page.
                                val stays = { tab == t && stack == screens }
                                Destination(hub, t, screens.lastOrNull(), { if (stays()) back() }, { if (stays()) open(it) })
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The names of the tabs have a fixed room. Their text stops growing at [most] times the normal size, before a word breaks. */
@Composable
private fun TabNames(most: Float, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalDensity provides LocalDensity.current.run { Density(density, fontScale.coerceAtMost(most)) }, content)

private val TAB_BAR = 64.dp

/** Fades a page out behind the tabs, which start [foot] over the end of the screen. Otherwise, its text crosses the gesture bar. */
private fun Modifier.fadesOut(page: Color, foot: Dp) = drawWithContent {
    drawContent()
    val start = size.height - foot.toPx()
    if (foot > 0.dp) drawRect(Brush.verticalGradient(listOf(page.copy(alpha = 0f), page), start, start + TAB_BAR.toPx()), Offset(0f, start))
}

/** The tabs float over the page in one capsule. A pill in the color of the page marks the selected tab, and only this tab shows its name. */
@Composable
private fun TabBar(tab: Tab, onTab: (Tab) -> Unit) = TabNames(LocalWindowInfo.current.containerDpSize.width / 330.dp) {
    val (bar, name) = barColors
    val (fill, ink) = tint(tab.liquid).chosen
    val pill by animateColorAsState(fill, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "pill")
    // A tab is one unit wide. The selected one is wider, because it shows its name.
    val wide = 2.4f
    val widths = Tab.entries.map { animateFloatAsState(if (it == tab) wide else 1f, MaterialTheme.motionScheme.defaultSpatialSpec(), label = it.title) }
    val units = Tab.entries.size - 1 + wide
    // The front end of the pill runs ahead of its rear end, so the pill stretches like a liquid.
    val start = tab.ordinal.toFloat()
    val left = remember { Animatable(start) }
    val right = remember { Animatable(start + wide) }
    LaunchedEffect(start) { left.animateTo(start, spring(0.8f, if (start < left.value) 900f else 300f)) }
    LaunchedEffect(start) { right.animateTo(start + wide, spring(0.8f, if (start + wide > right.value) 900f else 300f)) }
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 12.dp), Alignment.Center) {
        Surface(Modifier.widthIn(max = 480.dp).fillMaxWidth().height(TAB_BAR), CircleShape, bar, shadowElevation = 6.dp) {
            Layout(
                {
                    for (t in Tab.entries) {
                        // An icon has a light color on the bar, and a dark one while the pill is under it.
                        val covered by remember { derivedStateOf { widths.take(t.ordinal).fold(widths[t.ordinal].value / 2) { x, w -> x + w.value } in left.value..right.value } }
                        val color = if (covered) ink else name
                        Row(Modifier.clip(CircleShape).selectable(t == tab, role = Role.Tab) { onTab(t) }, Arrangement.Center, Alignment.CenterVertically) {
                            Symbol(if (t == tab) t.selected else t.icon, if (t == tab) null else t.title, tint = color)
                            AnimatedVisibility(t == tab, enter = fadeIn() + expandHorizontally(expandFrom = Alignment.Start), exit = fadeOut() + shrinkHorizontally(shrinkTowards = Alignment.Start)) {
                                Text(t.title, Modifier.padding(start = 8.dp), color, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                },
                Modifier.padding(9.dp).selectableGroup().drawBehind {
                    val unit = size.width / units
                    drawRoundRect(pill, Offset(left.value * unit, 0f), Size((right.value - left.value) * unit, size.height), CornerRadius(size.height / 2))
                },
            ) { tabs, room ->
                val cells = tabs.mapIndexed { i, it -> it.measure(Constraints.fixed((room.maxWidth * widths[i].value / units).roundToInt(), room.maxHeight)) }
                layout(room.maxWidth, room.maxHeight) { cells.fold(0) { x, cell -> cell.place(x, 0); x + cell.width } }
            }
        }
    }
}

/** The tabs at the side of a phone that lies on its side. The rail is 96 dp wide, and the longest name needs 66 dp. */
@Composable
private fun NavigationRail(tab: Tab, onTab: (Tab) -> Unit) = TabNames(1.25f) {
    WideNavigationRail(colors = WideNavigationRailDefaults.colors(containerColor = pageColor), arrangement = Arrangement.Center) {
        for (t in Tab.entries) WideNavigationRailItem(
            selected = t == tab,
            onClick = { onTab(t) },
            icon = { Symbol(if (t == tab) t.selected else t.icon, null) },
            label = { Text(t.title) },
            railExpanded = false,
            colors = tint(t.liquid).run { WideNavigationRailItemDefaults.colors(selectedIconColor = ink, selectedIndicatorColor = fill) },
        )
    }
}

/** What a part of a screen needs to fly to its place on the next screen. */
private class Flight(val layout: SharedTransitionScope, val screen: AnimatedVisibilityScope)

private val LocalFlight = compositionLocalOf<Flight?> { null }

/** Lets this part fly between two screens that both have a part with this [key]. */
@Composable
fun Modifier.flies(key: String): Modifier = LocalFlight.current?.run { with(layout) { sharedElement(rememberSharedContentState(key), screen) } } ?: this

/** Whether the screen has arrived, so that nothing flies any more. */
@Composable
fun arrived() = LocalFlight.current?.screen?.transition?.run { currentState == EnterExitState.Visible } ?: true

@Composable
private fun Destination(hub: Hub, tab: Tab, screen: String?, back: () -> Unit, open: (String) -> Unit) {
    if (screen == null) return Tinted(tab.liquid) { when (tab) {
        Tab.DEVICES -> DevicesScreen(hub, open)
        Tab.HISTORY -> HistoryScreen(hub)
        Tab.AUTOMATION -> AutomationScreen(hub)
        Tab.LAB -> ToolsScreen(hub, open)
    } }
    val argument = screen.substringAfter(':', "")
    val name = screen.substringBefore(':')
    Tinted(toolLiquid(name)) { when (name) {
        "device" -> DeviceScreen(hub, argument, back, open)
        "token" -> TokenScreen(hub, argument, back)
        "settings" -> SettingsScreen(hub, back, open)
        "log" -> LogScreen(hub, back)
        "licenses" -> LicensesScreen(back)
        "dashboard" -> Dashboard(hub, back)
        "picture" -> PictureScreen(hub, argument, back)
        "report" -> ReportScreen(hub, argument, back)
        "firmware" -> FirmwareScreen(hub, argument, back, open)
        "benchmark" -> BenchmarkScreen(hub, argument, back, open)
        "slow" -> SlowScreen(hub, argument, back, open)
        "cable" -> CableScreen(hub, back, open)
        "capacity" -> CapacityScreen(hub, back, open)
        "compare" -> CompareScreen(hub, back, open)
    } }
}
