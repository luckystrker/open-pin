package com.openpin.ui

import com.openpin.protocol.gateway.Command
import com.openpin.protocol.gateway.Endpoint
import com.openpin.protocol.sync.SyncSession

/**
 * The text of the three panels that show hub state: the configured agent
 * endpoints, the last gateway command and the offline-sync list.
 *
 * Pure string building over protocol types, so the wording is unit-tested on
 * the JVM without an Android runtime.
 */
object PanelText {

    /** One line per endpoint, or an explicit "none" state. */
    fun endpoints(list: List<Endpoint>): String =
        if (list.isEmpty()) {
            "no endpoints configured"
        } else {
            list.joinToString("\n") { ep ->
                ep.id + " (" + ep.effectivePolicy.name.lowercase() + ") " + ep.url
            }
        }

    /** The most recent command, its state and where it was routed. */
    fun command(commands: List<Command>): String {
        val last = commands.lastOrNull() ?: return "no command yet"
        return last.status.name.lowercase() + ": \"" + last.utterance + "\" -> " +
            (last.endpointId ?: "no endpoint")
    }

    /** The sessions the pin still holds, plus any transfer in flight. */
    fun sync(sessions: List<SyncSession>, progress: Triple<String, Long, Long>?): String {
        val sb = StringBuilder()
        if (sessions.isEmpty()) {
            sb.append("no stored sessions")
        } else {
            sessions.forEach { s ->
                sb.append(s.sessionId)
                    .append("  ")
                    .append(s.bytes)
                    .append(" bytes  ")
                    .append(if (s.synced) "synced" else "pending")
                    .append('\n')
            }
        }
        progress?.let {
            if (sb.isNotEmpty() && sb.last() != '\n') sb.append('\n')
            sb.append("fetching ")
                .append(it.first)
                .append(' ')
                .append(it.second)
                .append('/')
                .append(it.third)
        }
        return sb.toString().trim()
    }
}
