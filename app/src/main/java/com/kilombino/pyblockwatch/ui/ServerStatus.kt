package com.kilombino.pyblockwatch.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import com.kilombino.pyblockwatch.chain.ElectrumClient
import com.kilombino.pyblockwatch.chain.NodeEndpoint
import com.kilombino.pyblockwatch.ui.i18n.Text

/**
 * Whether the wallet's server is answering, in words, for the balance and for "Your node".
 *
 * The wallet only ever asks the server the user chose (or Kilombino's, when none is set): it never
 * switches to another one by itself. When that server stops answering (a node on the home network
 * seen from outside it, a VPN in the way) the figures on screen are the last ones it gave, and this
 * says so, with the time of its last answer, instead of a green "complete".
 */
internal object ServerStatus {

    /** "Your Electrum server 192.168.1.20:50001 isn't answering." and the like. */
    fun notAnswering(e: NodeEndpoint): String = when {
        e.rpc != null -> "Your node isn't answering."
        e.isCustom -> "Your Electrum server ${e.host}:${e.port} isn't answering."
        else -> "Kilombino's server isn't answering."
    }

    /** The time of the last answer this run ("14:05"), or null when it hasn't answered since the app opened. */
    fun clock(ms: Long): String? = if (ms <= 0) null else
        java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(ms))

    /** One line for "Your node": how the server in use answered the last look of the wallet. */
    fun answered(cs: ChainState?): String? = when {
        cs == null -> null
        cs.unreachable != null -> "Not answering now: the balance shown is the last one seen."
        else -> clock(cs.answeredAt)?.let { "Answered at $it." }
    }
}

/**
 * Under the balance, only while the server doesn't answer: which one, since when, and that no
 * other server is used instead. [detail] adds the technical reason (advanced mode).
 */
@Composable
internal fun ServerNotAnswering(cs: ChainState, endpoint: NodeEndpoint, detail: Boolean = false) {
    val why = cs.unreachable ?: return
    Column {
        Text(ServerStatus.notAnswering(endpoint), style = MaterialTheme.typography.bodySmall, color = Warn)
        Text(ServerStatus.clock(cs.answeredAt)?.let { "Its last answer was at $it." } ?: "It hasn't answered since the app opened.",
            style = MaterialTheme.typography.labelSmall, color = TextSoft)
        Text(if (endpoint.rpc == null && endpoint.isCustom && ElectrumClient.isLocal(endpoint.host))
                "Only this server is used, never another one instead. It is on your home network: away from it, or with a VPN that blocks it, it can't be reached."
            else "Only this server is used, never another one instead.",
            style = MaterialTheme.typography.labelSmall, color = TextFaint)
        if (detail) Text(why.take(160), style = MaterialTheme.typography.labelSmall, color = TextFaint)
    }
}
