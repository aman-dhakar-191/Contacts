package io.github.amandhakar.contacts.ui

import android.content.Context
import android.content.pm.PackageManager
import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import io.github.amandhakar.agenttools.AgentAccess
import io.github.amandhakar.agenttools.AgentActivityLog
import io.github.amandhakar.contacts.AppViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** Settings > AI agents > Agent apps and activity: who may use Contacts' tools, and every call they made. */
@Composable
fun AgentAccessScreen(vm: AppViewModel) {
    val ctx = LocalContext.current
    var agents by remember { mutableStateOf(emptyList<AgentAccess.Agent>()) }
    var log by remember { mutableStateOf(emptyList<AgentActivityLog.Entry>()) }
    var version by remember { mutableStateOf(0) }
    LaunchedEffect(version) {
        withContext(Dispatchers.IO) {
            agents = AgentAccess.list(ctx)
            log = AgentActivityLog.all(ctx)
        }
    }

    Page("Agent apps and activity", vm) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
            Text(
                "AI agent apps that asked to use Contacts. Remove one and it has to ask you again.",
                Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SectionLabel("Agent apps")
            GroupCard {
                if (agents.isEmpty()) {
                    InfoRow(null, "No agent app has asked yet")
                }
                for (a in agents) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        appIcon(ctx, a.packageName)?.let { Image(it, null, Modifier.padding(end = 16.dp).size(40.dp)) }
                        Column(Modifier.weight(1f)) {
                            Text(appLabel(ctx, a.packageName, a.label), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                (if (a.allowed) "Allowed" else "Not allowed") + " since " +
                                    DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(a.since)),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(onClick = { AgentAccess.remove(ctx, a.key); version++ }) { Text("Remove") }
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("Activity", Modifier.weight(1f))
                if (log.isNotEmpty()) {
                    TextButton(onClick = { AgentActivityLog.clear(ctx); version++ }, Modifier.padding(end = 12.dp, top = 8.dp)) {
                        Text("Clear")
                    }
                }
            }
            GroupCard {
                if (log.isEmpty()) {
                    InfoRow(null, "No calls yet", "Each call an agent app makes shows here: which tool, when and why. Kept on this phone for 30 days.")
                }
                log.take(100).forEachIndexed { i, e ->
                    if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(
                            "${toolTitle(e.tool)} · ${e.outcome}",
                            style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                            color = if (e.outcome == AgentActivityLog.DONE) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                        )
                        if (e.reason.isNotEmpty()) Text("“${e.reason}”", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "${appLabel(ctx, e.agentPackage, e.agentLabel)} · " +
                                DateUtils.getRelativeTimeSpanString(e.time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS) +
                                " · ${e.durationMs} ms",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (e.arguments.length > 2) {
                            Text(e.arguments, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (e.message.isNotEmpty()) {
                            Text(e.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** "call_number" -> "Call number". */
private fun toolTitle(name: String) = name.replace('_', ' ').replaceFirstChar { it.uppercase() }

private fun appLabel(ctx: Context, pkg: String, saved: String): String = try {
    ctx.packageManager.getApplicationInfo(pkg, 0).loadLabel(ctx.packageManager).toString()
} catch (_: PackageManager.NameNotFoundException) {
    saved.ifEmpty { pkg }
}

private fun appIcon(ctx: Context, pkg: String): ImageBitmap? = try {
    ctx.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap()
} catch (_: Exception) {
    null
}
