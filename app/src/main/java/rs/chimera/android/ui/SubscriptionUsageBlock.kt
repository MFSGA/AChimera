package rs.chimera.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import rs.chimera.android.R
import rs.chimera.android.backend.model.ProfileSubscriptionUsage
import rs.chimera.android.formatSize
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit

internal data class SubscriptionQuota(
    val used: Long,
    val remaining: Long?,
    val fractionUsed: Float?,
)

internal fun ProfileSubscriptionUsage.quota(): SubscriptionQuota? {
    // A partial response is not evidence that the missing counter is zero.
    val up = uploadBytes ?: return null
    val down = downloadBytes ?: return null
    val used = if (Long.MAX_VALUE - up < down) Long.MAX_VALUE else up + down
    val total = totalBytes?.takeIf { it > 0 }
    return SubscriptionQuota(
        used = used,
        remaining = total?.let { (it - used).coerceAtLeast(0) },
        fractionUsed = total?.let { (used.toDouble() / it).toFloat().coerceIn(0f, 1f) },
    )
}

internal enum class SubscriptionExpiry {
    CURRENT,
    SOON,
    EXPIRED,
}

private val warningWindow = TimeUnit.DAYS.toMillis(3)

internal fun subscriptionExpiry(expires: Long, now: Long): SubscriptionExpiry = when {
    now >= expires -> SubscriptionExpiry.EXPIRED
    now >= expires - warningWindow -> SubscriptionExpiry.SOON
    else -> SubscriptionExpiry.CURRENT
}

@Composable
internal fun SubscriptionUsageBlock(
    usage: ProfileSubscriptionUsage,
    modifier: Modifier = Modifier,
    onProfilesClick: (() -> Unit)? = null,
) {
    val quota = usage.quota()
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.subscription_record),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            if (onProfilesClick != null) {
                TextButton(onClick = onProfilesClick) { Text(stringResource(R.string.subscription_manage)) }
            }
        }
        val remaining = quota?.remaining
        val total = usage.totalBytes
        if (quota != null && remaining != null && total != null) {
            val exhausted = remaining == 0L
            val color = if (exhausted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
            Text(
                if (exhausted) stringResource(R.string.subscription_exhausted)
                else stringResource(R.string.subscription_remaining, formatSize(remaining)),
                style = MaterialTheme.typography.titleMedium,
                color = color,
            )
            LinearProgressIndicator(
                progress = { quota.fractionUsed ?: 0f },
                color = color,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                stringResource(R.string.subscription_usage, formatSize(quota.used), formatSize(total)),
                style = MaterialTheme.typography.bodySmall,
            )
        } else {
            val fields = listOfNotNull(
                quota?.let { stringResource(R.string.subscription_used, formatSize(it.used)) },
                if (quota == null) usage.uploadBytes?.let { stringResource(R.string.subscription_upload, formatSize(it)) } else null,
                if (quota == null) usage.downloadBytes?.let { stringResource(R.string.subscription_download, formatSize(it)) } else null,
                total?.let { stringResource(R.string.subscription_total, formatSize(it)) },
            )
            if (fields.isNotEmpty()) Text(fields.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
        }
        usage.expiresAtMillis?.let { SubscriptionExpiryText(it) }
    }
}

@Composable
private fun SubscriptionExpiryText(expires: Long) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val expiry by produceState(subscriptionExpiry(expires, System.currentTimeMillis()), expires, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Wake only at the two display boundaries. Recheck the clock on foreground entry.
            while (true) {
                val now = System.currentTimeMillis()
                value = subscriptionExpiry(expires, now)
                when (value) {
                    SubscriptionExpiry.CURRENT -> delay(expires - warningWindow - now)
                    SubscriptionExpiry.SOON -> delay(expires - now)
                    SubscriptionExpiry.EXPIRED -> break
                }
            }
        }
    }
    val label = when (expiry) {
        SubscriptionExpiry.CURRENT -> R.string.subscription_expiry
        SubscriptionExpiry.SOON -> R.string.subscription_expiring
        SubscriptionExpiry.EXPIRED -> R.string.subscription_expired
    }
    val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(expires))
    Text(
        stringResource(label, date),
        style = MaterialTheme.typography.bodySmall,
        color = if (expiry == SubscriptionExpiry.CURRENT) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
    )
}
