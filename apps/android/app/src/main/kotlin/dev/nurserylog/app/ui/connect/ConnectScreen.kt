package dev.nurserylog.app.ui.connect

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.retain.retain
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.R
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.ui.StorageBanner
import dev.nurserylog.app.ui.components.PrimaryButton
import dev.nurserylog.app.ui.components.SecondaryButton
import dev.nurserylog.app.ui.components.Wordmark

/** Learns the family's server and redeems a one-time code. Nothing is sent to an address before Continue. */
@Composable
fun ConnectScreen(app: AppModel) {
    val flow = retain { ConnectFlow(app) }
    val window = LocalWindowInfo.current.containerDpSize
    val sideBySide = window.width > 720.dp || window.width > window.height
    val night = flow.step != Step.Welcome || !sideBySide
    DisposableEffect(night) {
        app.nightOnTop = night
        onDispose { app.nightOnTop = false }
    }
    BackHandler(flow.step != Step.Welcome, flow::back)
    when (val step = flow.step) {
        Step.Welcome -> WelcomeStep(flow, sideBySide)
        Step.Scan -> ScanStep(flow)
        Step.Address -> AddressStep(flow)
        is Step.Form -> FormStep(flow, step)
    }
}

/** The artwork above the text, or beside it when there is room, as on the web. */
@Composable
private fun WelcomeStep(flow: ConnectFlow, sideBySide: Boolean) = BoxWithConstraints(Modifier.fillMaxSize().background(palette.paper)) {
    val artHeight = maxOf(255.dp, maxWidth * .76f)
    // One color has to do for every status icon, so beside the text the sky starts below them.
    if (sideBySide) Row(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))) {
        Artwork(Modifier.fillMaxWidth(.47f).fillMaxHeight(), wide = true)
        Box(Modifier.weight(1f).fillMaxHeight(), Alignment.Center) {
            WelcomeText(flow, Modifier.verticalScroll(rememberScrollState()), WindowInsetsSides.End)
        }
    } else {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Artwork(Modifier.fillMaxWidth().statusBarsPadding().height(artHeight), wide = false)
            WelcomeText(flow, Modifier.align(Alignment.CenterHorizontally), WindowInsetsSides.Horizontal)
        }
        // Text that scrolls up stays out from under the clock, which is white here in both themes.
        Spacer(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.safeDrawing).background(palette.nightSky))
    }
}

@Composable
private fun Artwork(modifier: Modifier, wide: Boolean) {
    Box(Modifier.background(palette.nightSky).then(modifier).clipToBounds()) {
        Image(
            painterResource(R.drawable.night), contentDescription = null,
            if (wide) Modifier.fillMaxWidth().align(Alignment.Center)
            // Taller than its frame. The frame cuts the hills, and the top of the sky runs into the status bar.
            else Modifier.fillMaxSize().offset(y = 32.dp).wrapContentHeight(BiasAlignment.Vertical(.24f), unbounded = true).fillMaxWidth(),
            contentScale = ContentScale.FillWidth,
        )
        Wordmark(
            Modifier
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Start))
                .padding(start = 20.dp, top = 14.dp),
            palette.white, framed = true,
        )
    }
}

@Composable
private fun WelcomeText(flow: ConnectFlow, modifier: Modifier, sides: WindowInsetsSides) = Column(
    modifier
        .windowInsetsPadding(WindowInsets.safeDrawing.only(sides + WindowInsetsSides.Bottom))
        .widthIn(max = 520.dp)
        .padding(horizontal = connectGutter, vertical = 31.dp),
) {
    Text(
        "Baby care,\ntogether.", Modifier.semantics { heading() }, maxLines = 2, softWrap = false, style = Type.welcome,
        // Large text shrinks to the line instead of breaking a word.
        autoSize = TextAutoSize.StepBased(20.sp, Type.welcome.fontSize),
    )
    Text(
        "See when your baby last ate, slept, or had a diaper change. Keep one private log that both of you can update.",
        Modifier.padding(top = 13.dp), color = palette.muted, style = Type.body.copy(fontSize = 16.8.sp, lineHeight = 1.44.em),
    )
    StorageBanner(flow.app, Modifier.padding(top = Spacing.stack))
    Column(Modifier.padding(top = 21.dp), Arrangement.spacedBy(Spacing.controls)) {
        PrimaryButton(
            "Connect this device", flow::start, Modifier.testTag("welcome-connect").connectAction(), icon = R.drawable.ic_scan_qr_code,
        )
        SecondaryButton(
            "Try a demo family", flow.app::startDemo, Modifier.testTag("welcome-demo").connectAction(), icon = R.drawable.ic_users_round,
        )
    }
    PrivacyNote("Family records stay on your server.", Modifier.padding(top = 14.dp))
}

/** The space on each side of the text. */
internal val connectGutter
    @Composable get() = if (LocalWindowInfo.current.containerDpSize.width <= 360.dp) Spacing.gutter else 25.dp

/** The buttons of this flow fill the width and are a little taller than elsewhere. */
internal fun Modifier.connectAction() = fillMaxWidth().heightIn(min = 52.dp)
