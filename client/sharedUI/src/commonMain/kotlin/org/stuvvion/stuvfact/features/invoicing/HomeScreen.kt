package org.stuvvion.stuvfact.features.invoicing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.stuvvion.stuvfact.core.auth.SessionUser
import org.stuvvion.stuvfact.di.AppContainer
import org.stuvvion.stuvfact.ui.GlassCard
import org.stuvvion.stuvfact.ui.GlassRow
import org.stuvvion.stuvfact.ui.InfoRow
import org.stuvvion.stuvfact.ui.Screen
import org.stuvvion.stuvfact.ui.SectionTitle
import org.stuvvion.stuvfact.ui.StateBox
import org.stuvvion.stuvfact.ui.StatusChip
import org.stuvvion.stuvfact.ui.dateTime
import org.stuvvion.stuvfact.ui.money
import org.stuvvion.stuvfact.ui.rememberLoader
import org.stuvvion.stuvfact.ui.statusLabel

/** Inicio: estado de contingencia del SRI (`/contingency/status`) y últimos comprobantes. */
@Composable
fun HomeScreen(container: AppContainer, user: SessionUser, onNewInvoice: () -> Unit, onOpen: (String) -> Unit) {
    val api = container.invoicing
    val contingency = rememberLoader(Unit) { api.contingency() }
    val recent = rememberLoader(Unit) { api.searchDocuments(DocumentFilter(limit = 5)) }

    Screen("Inicio", user.username) {
        Button(onClick = onNewInvoice, modifier = Modifier.fillMaxWidth()) { Text("Nueva factura") }
        contingency.data?.let { c ->
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    StatusChip(c.mode, if (c.mode == "CONTINGENCY") "SRI sin respuesta" else "SRI operativo")
                    InfoRow("Pendientes de autorización", c.pendingDocuments.toString())
                    c.pendingByState.forEach { (s, n) -> InfoRow("  ${statusLabel(s)}", n.toString()) }
                    c.sriUnavailableSince?.let { InfoRow("Sin respuesta desde", dateTime(it)) }
                    if (c.mode == "CONTINGENCY") Text(c.note, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        SectionTitle("Últimos comprobantes")
        StateBox(recent.loading, recent.error, empty = recent.data?.items?.isEmpty() == true, emptyText = "Aún no hay comprobantes", onRetry = { recent.reload() }) {
            GlassCard(Modifier.fillMaxWidth()) {
                recent.data?.items.orEmpty().forEach { d ->
                    GlassRow("${d.number} · ${d.buyerName}", "${money(d.total)} · ${dateTime(d.createdAt)}", trailing = { StatusChip(d.state) }, onClick = { onOpen(d.id) })
                }
            }
        }
    }
}
