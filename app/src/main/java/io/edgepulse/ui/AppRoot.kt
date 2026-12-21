package io.edgepulse.ui

import kotlinx.coroutines.flow.first
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import kotlin.math.roundToInt
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.animation.core.spring
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.gestures.TargetedFlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateTo
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.abs
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.background
import io.edgepulse.ui.components.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import kotlinx.coroutines.delay
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.edgepulse.telemetry.Permissions
import io.edgepulse.ui.screens.LiveScreen
import io.edgepulse.ui.screens.RemoteScreen
import io.edgepulse.ui.screens.SessionsScreen
import io.edgepulse.ui.screens.SettingsScreen
import kotlinx.coroutines.launch

data class PermissionState(val location: Boolean, val phone: Boolean, val notifications: Boolean) {
    val radioComplete: Boolean get() = location && phone
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppRoot(vm: MainViewModel, launching: Boolean = false) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val loaded by vm.settingsLoaded.collectAsStateWithLifecycle()
    val notice by vm.notices.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    fun readPermissions() = PermissionState(
        Permissions.hasLocation(context), Permissions.hasPhoneState(context), Permissions.hasNotifications(context),
    )
    var permissions by remember { mutableStateOf(readPermissions()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permissions = readPermissions()
    }
    // Permissions can change in system settings while the app is in the background.
    LifecycleResumeEffect(Unit) {
        permissions = readPermissions()
        onPauseOrDispose { }
    }
    // First-run permission prompts wait for the launch animation, so they do not appear over it.
    LaunchedEffect(loaded, launching) {
        if (loaded && !launching && !settings.onboarded) {
            vm.setOnboarded()
            if (!permissions.radioComplete || !permissions.notifications) launcher.launch(Permissions.runtime())
        }
    }
    LaunchedEffect(Unit) {
        vm.messages.collect { message ->
            // A newer message replaces the one on screen instead of queueing behind it.
            snackbar.currentSnackbarData?.dismiss()
            launch {
                val result = snackbar.showSnackbar(
                    message = message.text,
                    actionLabel = message.actionLabel,
                    // A message with an action stays long enough to be read and reached.
                    duration = if (message.actionLabel != null) SnackbarDuration.Indefinite else SnackbarDuration.Short,
                )
                if (result == SnackbarResult.ActionPerformed) message.onAction?.invoke()
            }
            if (message.actionLabel != null) {
                launch {
                    delay(8_000)
                    if (snackbar.currentSnackbarData?.visuals?.message == message.text) snackbar.currentSnackbarData?.dismiss()
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        vm.shares.collect { intent -> runCatching { context.startActivity(intent) } }
    }
    LaunchedEffect(notice) {
        notice?.let {
            vm.consumeNotice()
            snackbar.showSnackbar(it)
        }
    }

    val backdrop = rememberBackdrop()
    val overlays = remember { OverlayState() }
    val recording by vm.recording.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(initialPage = vm.tab.ordinal) { Tab.entries.size }

    // The pager is what the user moves; the view model's tab follows it, and can also ask it to move.
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { vm.tab = Tab.entries[it] }
    }
    LaunchedEffect(vm.tab) {
        // Only a request from elsewhere (a button that opens another screen) moves the pager.
        // When the tab changed because the pager itself came to rest, there is nothing to do,
        // and while a swipe is under way the pager is left alone: acting on a page it was only
        // passing through would pull it back in the middle of a run of quick swipes.
        snapshotFlow { pager.isScrollInProgress }.first { !it }
        if (pager.settledPage != vm.tab.ordinal) pager.animateScrollToPage(vm.tab.ordinal, animationSpec = Motion.glide())
    }

    // Held as state and read through a lambda, so the ticking clock recomposes only the record button.
    val elapsed = produceState<String?>(null, recording?.startedAt) {
        val startedAt = recording?.startedAt
        if (startedAt == null) {
            value = null
        } else {
            while (true) {
                value = Format.elapsed(System.currentTimeMillis() - startedAt)
                delay(500)
            }
        }
    }

    // Building a screen for the first time takes long enough to stall an animation that is
    // already running. So the other screens are built one at a time, while nothing is moving,
    // shortly after launch; by the first tab change they are all ready.
    var warmPages by remember { mutableIntStateOf(0) }
    LaunchedEffect(loaded, launching) {
        if (loaded && !launching) {
            while (warmPages < Tab.entries.size - 1) {
                delay(350)
                warmPages++
            }
        }
    }

    // A field should not look active once its keyboard has gone.
    val focusManager = LocalFocusManager.current
    val keyboardShown = WindowInsets.isImeVisible
    LaunchedEffect(keyboardShown) { if (!keyboardShown) focusManager.clearFocus() }

    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val navBottom = navInset + 10.dp
    val ftpDirty = vm.ftpDirty
    val probeDirty = vm.probeDirty
    val items = remember(ftpDirty, probeDirty) {
        Tab.entries.map { tab ->
            when (tab) {
                Tab.LIVE -> NavItem(tab.label, Icons.AutoMirrored.Outlined.ShowChart, Icons.AutoMirrored.Rounded.ShowChart)
                Tab.SESSIONS -> NavItem(tab.label, Icons.Outlined.Folder, Icons.Rounded.Folder)
                Tab.REMOTE -> NavItem(tab.label, Icons.Outlined.CloudUpload, Icons.Rounded.CloudUpload, flagged = ftpDirty)
                Tab.SETTINGS -> NavItem(tab.label, Icons.Outlined.Tune, Icons.Rounded.Tune, flagged = probeDirty)
            }
        }
    }

    val touchLight = remember { TouchLight() }
    CompositionLocalProvider(LocalOverlays provides overlays, LocalBackdrop provides backdrop, LocalTouchLight provides touchLight) {
        Box(Modifier.fillMaxSize().trackTouch(touchLight, scope)) {
            // Everything that floating glass blurs lives in this box; the glass itself sits outside it.
            // While a sheet or dialog is open, what is behind it is hidden from screen readers too.
            val behind = if (overlays.isShowing) Modifier.clearAndSetSemantics { } else Modifier
            Box(Modifier.fillMaxSize().backdropSource(backdrop).then(behind)) {
                Ground()
                CompositionLocalProvider(
                    LocalBottomInset provides navBottom + NavBarHeight,
                    LocalTopInset provides WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
                ) {
                    val statusInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                    val density = LocalDensity.current
                    val pageFling = remember(pager, density) { PageFling(pager, with(density) { 70.dp.toPx() }) }
                    // The page starts to follow the finger after a shorter dead zone than the
                    // system default, so a short swipe is not half over before anything moves.
                    // Only the pager gets this; everything inside each page keeps the usual one.
                    val viewConfiguration = LocalViewConfiguration.current
                    val eager = remember(viewConfiguration) {
                        object : ViewConfiguration by viewConfiguration {
                            override val touchSlop: Float get() = viewConfiguration.touchSlop * 0.45f
                        }
                    }
                    CompositionLocalProvider(LocalViewConfiguration provides eager) {
                    HorizontalPager(
                        state = pager,
                        modifier = Modifier
                            .fillMaxSize()
                            // Told of every touch as it lands, before anything else sees it, so
                            // the release rule knows where the page was when the finger arrived.
                            .pointerInput(pageFling) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                    pageFling.dragStarted()
                                }
                            },
                        beyondViewportPageCount = warmPages,
                        // A sideways swipe moves between screens, and the lens in the bar follows it.
                        userScrollEnabled = !overlays.isShowing,
                        flingBehavior = pageFling,
                        key = { it },
                    ) { page ->
                        if (loaded) {
                            val request = { launcher.launch(Permissions.runtime()) }
                            // Screens kept ready beside the visible one must not be reachable by a
                            // screen reader or take keyboard focus: if focus landed on one of them
                            // the pager would scroll away to show it.
                            val inFront = pager.currentPage == page
                            CompositionLocalProvider(
                                LocalPageActive provides (pager.settledPage == page),
                                LocalViewConfiguration provides viewConfiguration,
                            ) {
                                Box(
                                    Modifier
                                        .focusProperties { canFocus = inFront }
                                        .then(if (inFront) Modifier else Modifier.clearAndSetSemantics { }),
                                ) {
                                    when (Tab.entries[page]) {
                                        Tab.LIVE -> LiveScreen(vm, settings, permissions, request)
                                        Tab.SESSIONS -> SessionsScreen(vm, settings)
                                        Tab.REMOTE -> RemoteScreen(vm, settings)
                                        Tab.SETTINGS -> SettingsScreen(vm, settings)
                                    }
                                }
                            }
                        }
                    }
                    // Content dissolves as it scrolls up towards the status bar instead of being cut off.
                    }
                    EdgeFade(solid = statusInset * 0.95f, fade = statusInset * 0.05f + 40.dp)
                }
            }

            GlassNavBar(
                backdrop = backdrop,
                items = items,
                position = { pager.currentPage + pager.currentPageOffsetFraction },
                onSelect = { index, animated ->
                    scope.launch {
                        if (animated) pager.animateScrollToPage(index, animationSpec = Motion.glide()) else pager.scrollToPage(index)
                    }
                },
                recording = recording != null,
                recordingLabel = { elapsed.value },
                onToggleRecording = { vm.toggleRecording() },
                modifier = Modifier.align(Alignment.BottomCenter).padding(start = 14.dp, end = 14.dp, bottom = navBottom).then(behind),
            )

            OverlayHost(overlays)

            // Above overlays, so a message raised while a sheet is open is still seen.
            SnackbarHost(
                snackbar,
                Modifier.align(Alignment.BottomCenter).padding(bottom = navBottom + NavBarHeight + 8.dp).imePadding(),
            ) { data -> GlassSnackbar(data) }

            // Last, so the light under the finger lies over everything.
            TouchBloom(touchLight)
        }
    }
}

/** Space the floating navigation takes at the bottom of the screen; scrolling content pads by it. */
val LocalBottomInset = compositionLocalOf { 0.dp }

/** Height of the status bar; scrolling content starts below it but may scroll up underneath. */
val LocalTopInset = compositionLocalOf { 0.dp }

/** Whether the screen reading this is the one currently in front, rather than a neighbour kept ready beside it. */
val LocalPageActive = compositionLocalOf { true }

/**
 * What a page does when the finger lets go. The stock pager only goes on to the next page if the
 * swipe was fast or had already carried the page half-way; anything less is pulled back, which
 * feels like the screen resisting. Here the page goes the way it was being moved: any deliberate
 * flick in a direction commits to it, and so does a slow drag of more than a small fraction of
 * the width. Only a hesitant nudge returns. The settle starts at the finger's own speed, so there
 * is no change of pace at the moment of release.
 */
private class PageFling(private val pager: PagerState, private val flickSpeed: Float) : TargetedFlingBehavior {
    /**
     * The page that was in front when the finger went down. The pager's own idea of the settled
     * page is no use for this: it lags behind during quick successive swipes, while the previous
     * settle is still finishing, and measuring from it sends the page back where it came from.
     */
    private var origin = pager.currentPage

    /** The page a settle in progress is heading for, if the finger catches the page mid-flight. */
    private var heading: Int? = null

    /** Where the page was, in pages, when the finger went down; travel is measured from here. */
    private var touchedAt = pager.currentPage.toFloat()

    /** Call when a finger lands on the pager. */
    fun dragStarted() {
        // Caught in mid-flight, the page counts as already being where it was going, so a
        // second quick swipe carries on to the page after that instead of repeating the first.
        touchedAt = pager.currentPage + pager.currentPageOffsetFraction
        origin = heading ?: touchedAt.roundToInt()
        heading = null
    }

    override suspend fun ScrollScope.performFling(initialVelocity: Float, onRemainingDistanceUpdated: (Float) -> Unit): Float {
        val pageSize = (pager.layoutInfo.pageSize + pager.layoutInfo.pageSpacing).toFloat()
        if (pageSize <= 0f) return initialVelocity
        val position = pager.currentPage + pager.currentPageOffsetFraction
        // How far the finger itself has carried the page, whatever the page was doing before.
        val moved = position - touchedAt
        val flick = if (abs(initialVelocity) > flickSpeed) (if (initialVelocity > 0f) 1 else -1) else 0
        val direction = when {
            // A flick back against the way the page was dragged returns it; it does not go on
            // to the page on the other side.
            flick != 0 && moved * flick < -0.02f -> 0
            flick != 0 -> flick
            abs(moved) > 0.12f -> if (moved > 0f) 1 else -1
            else -> 0
        }
        val target = (origin + direction).coerceIn(0, pager.pageCount - 1)
        val distance = (target - position) * pageSize
        // A short swipe leaves most of the page still to travel, at whatever modest speed the
        // finger had. Left at that, the page would trail in slowly; so it is carried towards
        // where it is going at no less than a brisk pace.
        val brisk = pageSize * 1.9f
        val speed = when {
            distance > 0f -> maxOf(initialVelocity, brisk)
            distance < 0f -> minOf(initialVelocity, -brisk)
            else -> 0f
        }
        heading = target
        var last = 0f
        AnimationState(0f, speed).animateTo(distance, spring(dampingRatio = 1f, stiffness = 430f)) {
            val step = value - last
            val done = scrollBy(step)
            last = value
            onRemainingDistanceUpdated(distance - value)
            // Stop if something else has taken hold of the page, or it has reached an end.
            if (abs(step - done) > 0.5f) cancelAnimation()
        }
        // Reached only when the settle ran to its end; a new drag cancels it before this.
        heading = null
        return 0f
    }
}
