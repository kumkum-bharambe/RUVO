package com.ruvo.feature.today

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ruvo.data.ActivityItem
import com.ruvo.data.RuvoGraph
import com.ruvo.design.AccentButton
import com.ruvo.design.Chip
import com.ruvo.design.GhostButton
import com.ruvo.design.Haptics
import com.ruvo.design.Motion
import com.ruvo.design.PrimaryButton
import com.ruvo.design.Radius
import com.ruvo.design.Ruvo
import com.ruvo.design.RuvoIcons
import com.ruvo.design.RuvoSheet
import com.ruvo.design.Space
import com.ruvo.design.bucketName
import com.ruvo.engine.Bucket
import com.ruvo.engine.Direction
import com.ruvo.engine.IndianFormat
import kotlinx.coroutines.launch

private enum class Fling { CONFIRM, IGNORE, SHARE }

/**
 * The weekly sort: the week's detected payments as a card stack.
 * Right = confirm, left = ignore, up = mark shared, tap a bucket chip to re-file. Cards follow your finger
 * and fly off at your swipe speed. Every gesture also has a button and a TalkBack action.
 */
@Composable
fun SortStackScreen(onClose: () -> Unit, onShare: (String) -> Unit) {
    val state by RuvoGraph.repository.state.collectAsStateWithLifecycle()
    val c = Ruvo.colors
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val stack = state.toSort
    var sorted by remember { mutableIntStateOf(0) }
    val repo = RuvoGraph.repository

    fun act(item: ActivityItem, f: Fling) {
        sorted++
        when (f) {
            Fling.CONFIRM -> { Haptics.tick(view); com.ruvo.data.RuvoGraph.appScope.launch { repo.confirm(item.txn.id) } }
            Fling.IGNORE -> { Haptics.tick(view); com.ruvo.data.RuvoGraph.appScope.launch { repo.ignore(item.txn.id) } }
            Fling.SHARE -> { Haptics.split(view); com.ruvo.data.RuvoGraph.appScope.launch { repo.confirm(item.txn.id) }; onShare(item.txn.id) }
        }
    }

    // A sheet, like Quick add: the stack of cards, then the three buttons, then a reminder that dragging works too.
    RuvoSheet("Which bucket?", onClose, eyebrow = "Weekly sort", scrollable = false) {
        if (stack.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().height(CARD_HEIGHT).clip(RoundedCornerShape(Radius.card + 4.dp)).background(c.raised)
                    .border(1.dp, c.hairline, RoundedCornerShape(Radius.card + 4.dp)).padding(Space.xl),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.size(64.dp).clip(CircleShape).background(c.brand.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                    androidx.compose.material3.Icon(RuvoIcons.Check, null, Modifier.size(30.dp), tint = c.brandInk)
                }
                Spacer(Modifier.height(Space.sm))
                Text("All sorted", style = Ruvo.type.headline, color = c.ink)
                Spacer(Modifier.height(Space.xs))
                val r = state.runway
                Text(
                    if (sorted > 0) "You went through $sorted ${if (sorted == 1) "payment" else "payments"}. ${runwaySubline(r)}." else "Your week is sorted. ${runwaySubline(r)}.",
                    style = Ruvo.type.body, color = c.inkSoft, textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(Space.md))
            PrimaryButton("Back to Home", onClose, Modifier.fillMaxWidth())
            return@RuvoSheet
        }
        Text("Right to confirm · left to ignore · up if it was shared", style = Ruvo.type.caption, color = c.inkSoft)
        Spacer(Modifier.height(Space.sm))
        BoxWithConstraints(Modifier.fillMaxWidth().height(CARD_HEIGHT + 16.dp), contentAlignment = Alignment.TopCenter) {
            val widthPx = with(LocalDensity.current) { maxWidth.toPx() }
            stack.take(2).reversed().forEachIndexed { i, item ->
                val depth = stack.take(2).size - 1 - i
                key(item.txn.id) {
                    SwipeCard(item, depth, stack.size, widthPx, state.today, onFling = { act(item, it) }) { b -> com.ruvo.data.RuvoGraph.appScope.launch { repo.setBucket(item.txn.id, b) } }
                }
            }
        }
        Spacer(Modifier.height(Space.sm))
        val top = stack.first()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            GhostButton("Ignore", { act(top, Fling.IGNORE) }, Modifier.weight(1f))
            AccentButton("Shared", { act(top, Fling.SHARE) }, Modifier.weight(1f), accent = c.surface)
            PrimaryButton("Confirm", { act(top, Fling.CONFIRM) }, Modifier.weight(1f))
        }
        Spacer(Modifier.height(Space.sm))
        Text("Drag the card, or use the buttons", Modifier.fillMaxWidth(), style = Ruvo.type.caption, color = c.inkSoft, textAlign = TextAlign.Center)
    }
}

private val CARD_HEIGHT = 330.dp

@Composable
private fun SwipeCard(
    item: ActivityItem,
    depth: Int,
    left: Int,
    widthPx: Float,
    today: java.time.LocalDate,
    onFling: (Fling) -> Unit,
    onBucket: (Bucket) -> Unit,
) {
    val c = Ruvo.colors
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val reduced = Ruvo.reducedMotion
    val t = item.txn
    val credit = t.direction == Direction.CREDIT
    val shape = RoundedCornerShape(Radius.card + 4.dp)
    val drag = offset.value
    val hint = when {
        drag.x > 80f -> "Confirm"
        drag.x < -80f -> "Ignore"
        drag.y < -80f -> "Shared"
        else -> null
    }
    val gestures = if (depth == 0) Modifier.pointerInput(t.id) {
        detectDragGestures(
            onDragEnd = {
                val o = offset.value
                val f = when {
                    o.x > widthPx * 0.28f -> Fling.CONFIRM
                    o.x < -widthPx * 0.28f -> Fling.IGNORE
                    o.y < -widthPx * 0.3f -> Fling.SHARE
                    else -> null
                }
                scope.launch {
                    if (f == null) offset.animateTo(Offset.Zero, Motion.bouncy())
                    else {
                        val target = when (f) {
                            Fling.CONFIRM -> Offset(widthPx * 1.6f, o.y)
                            Fling.IGNORE -> Offset(-widthPx * 1.6f, o.y)
                            Fling.SHARE -> Offset(o.x, -widthPx * 2.2f)
                        }
                        if (!reduced) offset.animateTo(target, Motion.snappy())
                        onFling(f)
                    }
                }
            },
        ) { change, amount ->
            change.consume()
            scope.launch { offset.snapTo(offset.value + amount) }
        }
    } else Modifier

    Column(
        Modifier.fillMaxWidth().height(CARD_HEIGHT)
            .graphicsLayer {
                translationX = drag.x
                translationY = drag.y + depth * 14.dp.toPx()
                rotationZ = (drag.x / widthPx) * 12f
                val s = 1f - depth * 0.05f
                scaleX = s; scaleY = s
            }
            .then(gestures)
            // Solid, so the card underneath never shows through.
            .clip(shape).background(c.raised).border(1.dp, c.hairline, shape)
            .semantics {
                contentDescription = "${t.merchant}, ${IndianFormat.spoken(t.amount)}, ${IndianFormat.relativeDay(t.date, today)}"
                customActions = listOf(
                    CustomAccessibilityAction("Confirm") { onFling(Fling.CONFIRM); true },
                    CustomAccessibilityAction("Ignore") { onFling(Fling.IGNORE); true },
                    CustomAccessibilityAction("Mark shared") { onFling(Fling.SHARE); true },
                )
            }
            .padding(Space.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // The pill says what this is and how many are left; while dragging it shows what letting go will do.
            Text(
                hint ?: "${if (credit) "Money in" else "Payment"} · $left to sort",
                Modifier.clip(RoundedCornerShape(Radius.chip)).background(
                    when (hint) { "Confirm" -> c.brand; "Ignore" -> c.inkFaint; "Shared" -> c.fixedDeep; else -> c.ink.copy(alpha = 0.07f) },
                ).padding(horizontal = Space.sm, vertical = 6.dp),
                style = Ruvo.type.label, color = if (hint != null) c.onBrand else c.ink,
            )
            Spacer(Modifier.weight(1f))
            Text(IndianFormat.relativeDay(t.date, today), style = Ruvo.type.caption, color = c.inkSoft)
        }
        Spacer(Modifier.weight(1f))
        com.ruvo.design.MerchantLogo(t.merchant, t.category, size = 52.dp)
        Spacer(Modifier.height(Space.sm))
        Text(t.merchant, style = Ruvo.type.headline, color = c.ink, textAlign = TextAlign.Center)
        Text((if (credit) "+" else "−") + IndianFormat.rupees(t.amount), style = Ruvo.type.display, color = if (credit) c.brandInk else c.ink)
        Text(if (credit) t.category else "${t.category} · ${bucketName(t.bucket)}", style = Ruvo.type.caption, color = c.inkSoft)
        if (!credit) {
            Spacer(Modifier.height(Space.sm))
            // A payment is planned (Fixed) or everyday (Fuel); tap to re-file it. Goals fill by pouring, not by paying.
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                listOf(Bucket.FIXED, Bucket.FUEL).forEach { b -> Chip(bucketName(b), t.bucket == b, { onBucket(b) }, accent = c.bucket(b)) }
            }
        }
        Spacer(Modifier.weight(1f))
        Text(
            when (item.source) { com.ruvo.data.db.Source.DEMO -> "Sample"; com.ruvo.data.db.Source.SMS -> "From your bank SMS"; else -> "Added by you" },
            style = Ruvo.type.caption, color = c.inkFaint,
        )
    }
}
