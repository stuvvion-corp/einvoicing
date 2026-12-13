package org.stuvvion.stuvfact.features.invoicing

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.stuvvion.stuvfact.di.AppContainer
import org.stuvvion.stuvfact.ui.ConfirmDialog
import org.stuvvion.stuvfact.ui.FormDialog
import org.stuvvion.stuvfact.ui.GlassCard
import org.stuvvion.stuvfact.ui.GlassRow
import org.stuvvion.stuvfact.ui.InfoRow
import org.stuvvion.stuvfact.ui.Screen
import org.stuvvion.stuvfact.ui.SectionTitle
import org.stuvvion.stuvfact.ui.StateBox
import org.stuvvion.stuvfact.ui.StatusChip
import org.stuvvion.stuvfact.ui.dateTime
import org.stuvvion.stuvfact.ui.errorOrNull
import org.stuvvion.stuvfact.ui.money
import org.stuvvion.stuvfact.ui.rememberLoader
import org.stuvvion.stuvfact.ui.statusLabel

private val STATE_FILTERS = listOf("AUTHORIZED", "PROCESSING", "SUBMISSION_UNCERTAIN", "RETURNED", "NOT_AUTHORIZED", "FAILED")

/** Comprobantes emitidos: búsqueda (`/documents/search`), filtros por estado y paginación. */
@Composable
fun DocumentsScreen(container: AppContainer, onOpen: (String) -> Unit) {
    val api = container.invoicing
    var q by remember { mutableStateOf("") }
    var state by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf(DocumentFilter()) }
    val page = rememberLoader(filter) { api.searchDocuments(filter) }

    Screen("Comprobantes", page.data?.let { "${it.total} en total" }, actions = {
        OutlinedTextField(q, { q = it }, label = { Text("Número, clave de acceso, RUC o cliente") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            STATE_FILTERS.forEach { s -> FilterChip(selected = state == s, onClick = { state = if (state == s) null else s }, label = { Text(statusLabel(s)) }) }
        }
        Button(onClick = { filter = DocumentFilter(state = state, q = q.trim().ifBlank { null }) }) { Text("Buscar") }
    }) {
        val data = page.data
        StateBox(page.loading, page.error, empty = data?.items?.isEmpty() == true, onRetry = { page.reload() }) {
            GlassCard(Modifier.fillMaxWidth()) {
                data?.items.orEmpty().forEach { d ->
                    GlassRow(
                        "${DocumentTypes.LABELS[d.documentType] ?: d.documentType} ${d.number}",
                        "${d.buyerName} · ${money(d.total)} · ${dateTime(d.createdAt)}",
                        trailing = { StatusChip(d.state) },
                        onClick = { onOpen(d.id) },
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (filter.offset > 0) TextButton(onClick = { filter = filter.copy(offset = maxOf(0, filter.offset - filter.limit)) }) { Text("Anterior") }
                if (data != null && filter.offset + filter.limit < data.total) TextButton(onClick = { filter = filter.copy(offset = filter.offset + filter.limit) }) { Text("Siguiente") }
            }
        }
    }
}

/**
 * Detalle de un comprobante: estado técnico y tributario, reintento (estados no finales), XML autorizado y anulación.
 * Mientras el estado no es final se consulta de nuevo cada 5 s (el envío al SRI es asíncrono).
 */
@Composable
fun DocumentDetailScreen(container: AppContainer, id: String, isOwner: Boolean) {
    val api = container.invoicing
    val doc = rememberLoader(id) { api.document(id) }
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var xml by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(doc.data?.state) {
        val d = doc.data ?: return@LaunchedEffect
        if (!d.isFinal) { delay(5_000); doc.reload() }
    }

    Screen("Comprobante", doc.data?.accessKey) {
        StateBox(doc.loading && doc.data == null, doc.error, onRetry = { doc.reload() }) {
            val d = doc.data ?: return@StateBox
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { StatusChip(d.state); StatusChip(d.taxStatus, "SRI: ${d.taxStatus}") }
                    InfoRow("Tipo", DocumentTypes.LABELS[d.documentType] ?: d.documentType)
                    InfoRow("Secuencial", d.sequential.toString().padStart(9, '0'))
                    InfoRow("Ambiente", if (d.environment == 2) "Producción" else "Pruebas")
                    InfoRow("Total", money(d.total))
                    InfoRow("Creado", dateTime(d.createdAt))
                    InfoRow("Autorización", d.authorizationNumber ?: "—")
                    InfoRow("Autorizado", dateTime(d.authorizedAt))
                    d.lastError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!d.isFinal) OutlinedButton(onClick = {
                    scope.launch { message = api.retry(id).errorOrNull() ?: "Reintento encolado"; doc.reload() }
                }) { Text("Reintentar envío") }
                if (d.state == "AUTHORIZED") OutlinedButton(onClick = {
                    scope.launch { val r = api.xml(id); xml = r.getOrNull(); message = r.errorOrNull() }
                }) { Text("Ver XML autorizado") }
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (d.state == "AUTHORIZED") VoidSection(container, id, isOwner)
        }
    }

    xml?.let { content ->
        AlertDialog(
            onDismissRequest = { xml = null },
            confirmButton = { TextButton(onClick = { xml = null }) { Text("Cerrar") } },
            title = { Text("XML autorizado") },
            text = {
                SelectionContainer {
                    Text(content, Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
            },
        )
    }
}

/** Anulación: el SRI no ofrece servicio web; se evalúa elegibilidad y se registra el seguimiento (solo OWNER actúa). */
@Composable
private fun VoidSection(container: AppContainer, id: String, isOwner: Boolean) {
    val api = container.invoicing
    val eligibility = rememberLoader(id) { api.voidEligibility(id) }
    val requests = rememberLoader(id) { api.voidRequests(id) }
    var requesting by remember { mutableStateOf(false) }
    var filing by remember { mutableStateOf<VoidRequest?>(null) }
    var deciding by remember { mutableStateOf<Pair<VoidRequest, Boolean>?>(null) }
    var cancelling by remember { mutableStateOf<VoidRequest?>(null) }
    val reloadAll = { eligibility.reload(); requests.reload() }

    SectionTitle("Anulación")
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            eligibility.data?.let { e ->
                Text(e.reason, style = MaterialTheme.typography.bodyMedium)
                e.deadline?.let { InfoRow("Plazo", dateTime(it)) }
                e.alternative?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (e.eligible && isOwner) Button(onClick = { requesting = true }) { Text("Solicitar anulación") }
            }
            eligibility.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            requests.data.orEmpty().forEach { r ->
                GlassRow(r.reason, "${r.nextStep} · plazo ${dateTime(r.deadline)}", trailing = { StatusChip(r.status) })
                if (isOwner) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    when (r.status) {
                        "REQUESTED" -> {
                            TextButton(onClick = { filing = r }) { Text("Presentada en SRI") }
                            TextButton(onClick = { cancelling = r }) { Text("Cancelar") }
                        }
                        "FILED_IN_SRI" -> {
                            TextButton(onClick = { deciding = r to true }) { Text("Receptor aceptó") }
                            TextButton(onClick = { deciding = r to false }) { Text("Receptor rechazó") }
                        }
                    }
                }
            }
        }
    }

    if (requesting) {
        var reason by remember { mutableStateOf("") }
        FormDialog("Solicitar anulación", "Solicitar", canSubmit = reason.trim().length >= 5, onDismiss = { requesting = false }, submit = {
            api.requestVoid(id, reason.trim()).errorOrNull().also { if (it == null) reloadAll() }
        }) {
            OutlinedTextField(reason, { reason = it }, label = { Text("Motivo") }, modifier = Modifier.fillMaxWidth())
        }
    }
    filing?.let { r ->
        var ref by remember { mutableStateOf("") }
        FormDialog("Registrar presentación en el SRI", "Guardar", canSubmit = true, onDismiss = { filing = null }, submit = {
            api.markVoidFiled(r.id, ref.trim().ifBlank { null }).errorOrNull().also { if (it == null) reloadAll() }
        }) {
            OutlinedTextField(ref, { ref = it }, label = { Text("Referencia del SRI (opcional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
    }
    deciding?.let { (r, confirmed) ->
        ConfirmDialog(
            if (confirmed) "Confirmar anulación" else "Registrar rechazo",
            if (confirmed) "El receptor aceptó la anulación en el portal del SRI." else "El receptor rechazó la anulación en el portal del SRI.",
            "Registrar", onDismiss = { deciding = null },
        ) { api.voidReceiverDecision(r.id, confirmed).errorOrNull().also { if (it == null) reloadAll() } }
    }
    cancelling?.let { r ->
        ConfirmDialog("Cancelar solicitud", "La solicitud de anulación quedará cancelada.", "Cancelar solicitud", onDismiss = { cancelling = null }) {
            api.cancelVoid(r.id).errorOrNull().also { if (it == null) reloadAll() }
        }
    }
}
