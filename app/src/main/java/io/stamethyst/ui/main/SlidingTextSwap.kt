package io.stamethyst.ui.main

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow

private val SLIDING_TEXT_STAGE_DELIMITERS = listOf("…", "...", "：", ": ")
private val SLIDING_TEXT_DYNAMIC_TOKEN_REGEX = Regex("""\d+(?:[.,]\d+)?\s*(?:%|KB/s|MB/s|GB/s|B/s|KB|MB|GB|B|ms|s)?""", RegexOption.IGNORE_CASE)
private val SLIDING_TEXT_WHITESPACE_REGEX = Regex("""\s+""")

/**
 * Extracts a stable stage key from a progress/status message so [SlidingTextSwap] animates only
 * when the logical stage changes, while live counters/bytes/percentages update in place without
 * bouncing the entire line on every tick.
 */
internal fun slidingTextStageKey(text: String): String {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return ""
    var prefix = trimmed
    for (delimiter in SLIDING_TEXT_STAGE_DELIMITERS) {
        val index = prefix.indexOf(delimiter)
        if (index > 0) {
            prefix = prefix.substring(0, index)
        }
    }
    val normalized = prefix
        .replace(SLIDING_TEXT_DYNAMIC_TOKEN_REGEX, "")
        .replace(SLIDING_TEXT_WHITESPACE_REGEX, " ")
        .trim()
        .trimEnd('(', '（', '/', '-', '·', ':', '：', '.', '…')
        .trim()
    return normalized.ifEmpty { trimmed }
}

/**
 * Swaps [text] with the vertical slide-fade the market load progress bar uses
 * (WorkshopLoadProgressBar): the incoming line fades in from half a line below while the outgoing
 * line fades out upward.
 *
 * The container size is snapped rather than animated so a row whose height is already fixed does
 * not pay a layout pass per frame; the incoming and outgoing lines overlap for the duration. Wrap
 * the surrounding column in `Modifier.animateContentSize` when a swap can change the row count.
 *
 * Pass a stable [transitionKey] whenever [text] contains frequently ticking values (such as ETA
 * countdowns, byte counts, or percentages) so the slide triggers only on stage changes while
 * numeric updates happen smoothly in place.
 */
@Composable
internal fun SlidingTextSwap(
    text: String,
    modifier: Modifier = Modifier,
    transitionKey: Any = text,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val textByKey = remember { mutableMapOf<Any, String>() }
    textByKey[transitionKey] = text
    if (textByKey.size > 4) {
        val iterator = textByKey.entries.iterator()
        while (textByKey.size > 4 && iterator.hasNext()) {
            if (iterator.next().key != transitionKey) {
                iterator.remove()
            }
        }
    }
    AnimatedContent(
        targetState = transitionKey,
        transitionSpec = {
            (
                fadeIn(animationSpec = tween(durationMillis = 200)) +
                    slideInVertically(animationSpec = tween(durationMillis = 220)) { height -> height / 2 }
                ) togetherWith (
                fadeOut(animationSpec = tween(durationMillis = 140)) +
                    slideOutVertically(animationSpec = tween(durationMillis = 220)) { height -> -height / 2 }
                ) using SizeTransform(clip = false) { _, _ -> snap() }
        },
        label = "slidingTextSwap",
        modifier = modifier,
    ) { animatedKey ->
        val animatedText = if (animatedKey == transitionKey) {
            text
        } else {
            textByKey[animatedKey] ?: text
        }
        Text(
            text = animatedText,
            style = style,
            color = color,
            fontWeight = fontWeight,
            maxLines = maxLines,
            overflow = overflow,
        )
    }
}
