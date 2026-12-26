package io.github.tiper.vigil.ui.feed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.tiper.vigil.core.ui.resources.Res
import io.github.tiper.vigil.core.ui.resources.certificate_changed_body
import io.github.tiper.vigil.core.ui.resources.certificate_changed_title
import io.github.tiper.vigil.core.ui.resources.certificate_fingerprint
import io.github.tiper.vigil.core.ui.resources.certificate_new_body
import io.github.tiper.vigil.core.ui.resources.certificate_new_title
import io.github.tiper.vigil.core.ui.resources.certificate_not_now
import io.github.tiper.vigil.core.ui.resources.certificate_trust
import io.github.tiper.vigil.core.ui.resources.feed_busy
import io.github.tiper.vigil.core.ui.resources.feed_busy_hint
import io.github.tiper.vigil.core.ui.resources.feed_changed_certificate
import io.github.tiper.vigil.core.ui.resources.feed_changed_certificate_hint
import io.github.tiper.vigil.core.ui.resources.feed_connecting
import io.github.tiper.vigil.core.ui.resources.feed_dropped
import io.github.tiper.vigil.core.ui.resources.feed_dropped_hint
import io.github.tiper.vigil.core.ui.resources.feed_edit
import io.github.tiper.vigil.core.ui.resources.feed_new_certificate
import io.github.tiper.vigil.core.ui.resources.feed_new_certificate_hint
import io.github.tiper.vigil.core.ui.resources.feed_not_allowed
import io.github.tiper.vigil.core.ui.resources.feed_not_allowed_hint
import io.github.tiper.vigil.core.ui.resources.feed_not_found
import io.github.tiper.vigil.core.ui.resources.feed_not_found_hint
import io.github.tiper.vigil.core.ui.resources.feed_other_network
import io.github.tiper.vigil.core.ui.resources.feed_refused
import io.github.tiper.vigil.core.ui.resources.feed_refused_hint
import io.github.tiper.vigil.core.ui.resources.feed_retry
import io.github.tiper.vigil.core.ui.resources.feed_review_certificate
import io.github.tiper.vigil.core.ui.resources.feed_unknown_host
import io.github.tiper.vigil.core.ui.resources.feed_unknown_host_hint
import io.github.tiper.vigil.core.ui.resources.feed_unreachable
import io.github.tiper.vigil.core.ui.resources.feed_unsupported
import io.github.tiper.vigil.core.ui.resources.feed_unsupported_hint
import io.github.tiper.vigil.core.ui.resources.feed_untrusted
import io.github.tiper.vigil.core.ui.resources.feed_untrusted_hint
import io.github.tiper.vigil.core.ui.resources.feed_wrong_password
import io.github.tiper.vigil.core.ui.resources.feed_wrong_password_hint
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.ui.icons.VigilIcons
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Why there's no picture and what can be done about it, as far as the space allows.
 *
 * @param network the camera's network, when this device isn't on it: likelier the reason than anything about the camera.
 */
@Composable
internal fun FeedProblem(
    failure: FeedFailure,
    trying: Boolean,
    onRetry: (() -> Unit)?,
    onEdit: (() -> Unit)?,
    certificate: String?,
    onTrust: ((String) -> Unit)?,
    network: String? = null,
    brief: Boolean = false,
) {
    val words = failure.words()
    // A camera that refuses at once is only retried, which is nothing to flash at anyone.
    val visiblyTrying by produceState(false, trying) {
        if (trying) delay(SPINNER_DELAY)
        value = trying
    }
    // Asked for, though, it has to be seen to, even if the camera refuses before a spinner would be due.
    var asked by remember { mutableStateOf(false) }
    if (asked) LaunchedEffect(Unit) {
        delay(ASKED_SHOWS)
        asked = false
    }
    val showsTrying = visiblyTrying || asked
    var reviewing by remember(certificate) { mutableStateOf(false) }
    if (reviewing && certificate != null && onTrust != null) {
        CertificateDialog(
            certificate,
            changed = failure == FeedFailure.ChangedCertificate,
            onTrust = {
                // Out of the way of what the screen says if that can't be saved.
                reviewing = false
                onTrust(certificate)
            },
            onDismiss = { reviewing = false },
        )
    }
    if (brief) {
        // Above the middle: the screen's own words are at the bottom.
        Box(Modifier.fillMaxSize(), contentAlignment = BiasAlignment(0f, -0.6f)) {
            Icon(words.icon, contentDescription = null, tint = Color.White.copy(alpha = 0.6f), modifier = Modifier.size(28.dp))
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val roomy = maxWidth >= ROOMY_WIDTH && maxHeight >= ROOMY_HEIGHT
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            // The buttons must stay reachable, whatever the picture's shape leaves for them.
            modifier = Modifier
                .then(if (roomy) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .widthIn(max = 360.dp)
                .padding(horizontal = if (roomy) 24.dp else 8.dp, vertical = 8.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Icon(words.icon, contentDescription = null, tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(if (roomy) 40.dp else 20.dp))
            Text(
                stringResource(words.title),
                color = Color.White,
                style = if (roomy) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.Center,
                maxLines = if (roomy) Int.MAX_VALUE else 2,
                modifier = Modifier.padding(top = if (roomy) 12.dp else 4.dp),
            )
            if (roomy) {
                Text(
                    when {
                        showsTrying && certificate == null -> stringResource(Res.string.feed_connecting)
                        network != null -> stringResource(Res.string.feed_other_network, network)
                        else -> stringResource(words.hint)
                    },
                    color = Color.White.copy(alpha = 0.8f),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (onRetry != null || onEdit != null) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        modifier = Modifier.padding(top = 16.dp),
                    ) {
                        if (certificate != null && onTrust != null) {
                            FilledTonalButton(onClick = { reviewing = true }) { Text(stringResource(Res.string.feed_review_certificate)) }
                        } else onRetry?.let { FilledTonalButton(onClick = { asked = true; it() }, enabled = !showsTrying) { Text(stringResource(Res.string.feed_retry)) } }
                        onEdit?.let {
                            TextButton(onClick = it) { Text(stringResource(Res.string.feed_edit), color = Color.White) }
                        }
                    }
                }
            }
        }
    }
}

/** What went wrong, in a few words. */
@Composable
fun FeedFailure.title(): String = stringResource(words().title)

/** What to do about it. */
@Composable
fun FeedFailure.hint(): String = stringResource(words().hint)

private class FailureWords(val icon: ImageVector, val title: StringResource, val hint: StringResource)

private fun FeedFailure.words(): FailureWords = when (this) {
    FeedFailure.Unreachable -> FailureWords(VigilIcons.WifiOff, Res.string.feed_unreachable, unreachableHint)
    FeedFailure.Refused -> FailureWords(VigilIcons.WifiOff, Res.string.feed_refused, Res.string.feed_refused_hint)
    FeedFailure.UnknownHost -> FailureWords(VigilIcons.WifiOff, Res.string.feed_unknown_host, Res.string.feed_unknown_host_hint)
    FeedFailure.Untrusted -> FailureWords(VigilIcons.Lock, Res.string.feed_untrusted, Res.string.feed_untrusted_hint)
    FeedFailure.WrongPassword -> FailureWords(VigilIcons.Lock, Res.string.feed_wrong_password, Res.string.feed_wrong_password_hint)
    FeedFailure.NotAllowed -> FailureWords(VigilIcons.Lock, Res.string.feed_not_allowed, Res.string.feed_not_allowed_hint)
    FeedFailure.Busy -> FailureWords(Icons.Default.Warning, Res.string.feed_busy, Res.string.feed_busy_hint)
    FeedFailure.NotFound -> FailureWords(Icons.Default.Warning, Res.string.feed_not_found, Res.string.feed_not_found_hint)
    FeedFailure.Unsupported -> FailureWords(Icons.Default.Warning, Res.string.feed_unsupported, Res.string.feed_unsupported_hint)
    FeedFailure.Dropped -> FailureWords(VigilIcons.WifiOff, Res.string.feed_dropped, Res.string.feed_dropped_hint)
    FeedFailure.NewCertificate -> FailureWords(VigilIcons.Lock, Res.string.feed_new_certificate, Res.string.feed_new_certificate_hint)
    FeedFailure.ChangedCertificate -> FailureWords(Icons.Default.Warning, Res.string.feed_changed_certificate, Res.string.feed_changed_certificate_hint)
}

/** Shows what [certificate] is before it's accepted: a camera that can't be checked is the user's to vouch for. */
@Composable
private fun CertificateDialog(certificate: String, changed: Boolean, onTrust: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (changed) Res.string.certificate_changed_title else Res.string.certificate_new_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(if (changed) Res.string.certificate_changed_body else Res.string.certificate_new_body))
                Text(stringResource(Res.string.certificate_fingerprint), style = MaterialTheme.typography.labelMedium)
                Text(certificate.chunked(4).joinToString(" "), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        },
        confirmButton = { TextButton(onClick = onTrust) { Text(stringResource(Res.string.certificate_trust)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.certificate_not_now)) } },
    )
}

internal val ROOMY_WIDTH = 220.dp
private val ROOMY_HEIGHT = 200.dp

@Composable
internal fun FeedMessage(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = Color.White,
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Center,
        modifier = modifier.padding(16.dp),
    )
}

private val ASKED_SHOWS = 1.seconds
