package org.stuvvion.stuvfact.features.invoicing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.time.Clock
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import org.stuvvion.stuvfact.core.http.ApiResult
import org.stuvvion.stuvfact.core.http.userMessage
import org.stuvvion.stuvfact.core.money.Decimal
import org.stuvvion.stuvfact.di.AppContainer
import org.stuvvion.stuvfact.ui.GlassCard
import org.stuvvion.stuvfact.ui.GlassRow
import org.stuvvion.stuvfact.ui.InfoRow
import org.stuvvion.stuvfact.ui.Picker
import org.stuvvion.stuvfact.ui.Screen
import org.stuvvion.stuvfact.ui.SectionTitle
import org.stuvvion.stuvfact.ui.StateBox
import org.stuvvion.stuvfact.ui.money
import org.stuvvion.stuvfact.ui.rememberLoader

/** Fecha civil de Ecuador continental: la fecha de emisión del comprobante no depende de la zona del dispositivo. */
internal fun ecuadorToday(): String = Clock.System.todayIn(TimeZone.of("America/Guayaquil")).toString()

private class LineDraft(code: String = "", description: String = "", quantity: String = "1", price: String = "", vat: VatRate = VatRate.FIFTEEN) {
    var code by mutableStateOf(code)
    var description by mutableStateOf(description)
    var quantity by mutableStateOf(quantity)
    var price by mutableStateOf(price)
    var discount by mutableStateOf("0")
    var vat by mutableStateOf(vat)
    fun toLine() = InvoiceLine(code.trim(), description.trim(), quantity.trim(), price.trim(), discount.trim().ifBlank { "0" }, vat.name)
}

/**
 * Emisión de factura (`POST /invoices`). La clave de idempotencia se fija por intento: si la red falla y el usuario reintenta,
 * se reenvía la misma clave y el backend devuelve el mismo comprobante. Cambiar el contenido genera una clave nueva.
 * Un solo pago por el total calculado (el backend exige que la suma de pagos coincida con el total).
 */
@Composable
fun NewInvoiceScreen(container: AppContainer, onEmitted: (String) -> Unit) {
    val api = container.invoicing
    val scope = rememberCoroutineScope()
    val issuers = rememberLoader(Unit) { api.issuers() }
    var issuer by remember { mutableStateOf<Issuer?>(null) }
    val points = rememberLoader(issuer?.id) { issuer?.let { api.emissionPoints(it.id) } }
    var point by remember { mutableStateOf<EmissionPoint?>(null) }

    var idType by remember { mutableStateOf("05") }
    var buyerId by remember { mutableStateOf("") }
    var buyerName by remember { mutableStateOf("") }
    var buyerEmail by remember { mutableStateOf("") }
    var buyerAddress by remember { mutableStateOf("") }
    val lines = remember { mutableStateListOf(LineDraft()) }
    var method by remember { mutableStateOf("01") }
    var pickContact by remember { mutableStateOf(false) }
    var pickItem by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf<Pair<EmitInvoiceRequest, String>?>(null) }

    val activePoints = points.data.orEmpty().filter { it.active }
    LaunchedEffect(issuers.data) { if (issuer == null) issuers.data?.singleOrNull()?.let { issuer = it } }
    LaunchedEffect(points.data) { if (point == null) activePoints.singleOrNull()?.let { point = it } }

    val totals = InvoiceMath.totals(lines.map { it.toLine() })
    val consumerFinal = idType == BuyerIdTypes.CONSUMER_FINAL
    val linesValid = lines.isNotEmpty() && lines.all { l ->
        l.code.isNotBlank() && l.description.isNotBlank() && (Decimal.parse(l.quantity)?.let { it > Decimal.ZERO } == true) &&
            (Decimal.parse(l.price)?.let { it >= Decimal.ZERO } == true)
    }
    val canEmit = !busy && point != null && totals != null && linesValid && buyerId.isNotBlank() && buyerName.isNotBlank() &&
        PaymentMethods.isValid(method) && (buyerEmail.isBlank() || '@' in buyerEmail)

    Screen("Nueva factura", issuer?.let { "${it.legalName} · ${if (it.environment == 2) "Producción" else "Pruebas"}" }) {
        StateBox(issuers.loading, issuers.error, empty = issuers.data?.isEmpty() == true, emptyText = "Registre un emisor en Configuración", onRetry = { issuers.reload() }) {
            SectionTitle("Emisor")
            Picker("Emisor", issuers.data.orEmpty(), issuer, { "${it.taxId} · ${it.legalName}" }, { issuer = it; point = null })
            Picker("Punto de emisión", activePoints, point, { it.label }, { point = it })
            issuer?.let { if (!it.hasCertificate) Text("El emisor no tiene certificado de firma cargado.", color = MaterialTheme.colorScheme.error) }

            SectionTitle("Cliente")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Picker("Tipo", BuyerIdTypes.LABELS.keys.toList(), idType, { BuyerIdTypes.LABELS.getValue(it) }, { t ->
                    idType = t ?: "05"
                    if (idType == BuyerIdTypes.CONSUMER_FINAL) { buyerId = BuyerIdTypes.CONSUMER_FINAL_ID; buyerName = "CONSUMIDOR FINAL" }
                }, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { pickContact = true }) { Text("Desde contactos") }
            }
            OutlinedTextField(buyerId, { if (!consumerFinal) buyerId = it.trim() }, label = { Text("Identificación") }, singleLine = true, readOnly = consumerFinal, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(buyerName, { buyerName = it }, label = { Text("Razón social / nombres") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(buyerEmail, { buyerEmail = it.trim() }, label = { Text("Correo (opcional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(buyerAddress, { buyerAddress = it }, label = { Text("Dirección (opcional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())

            SectionTitle("Detalle")
            lines.forEachIndexed { i, l -> LineEditor(i + 1, l, totals?.lineNets?.getOrNull(i)?.toString(), onRemove = if (lines.size > 1) ({ lines.removeAt(i) }) else null) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { lines.add(LineDraft()) }) { Text("Agregar línea") }
                OutlinedButton(onClick = { pickItem = true }) { Text("Desde catálogo") }
            }

            SectionTitle("Totales y pago")
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (totals == null) Text("Revise cantidades, precios y descuentos.", color = MaterialTheme.colorScheme.error)
                    else {
                        InfoRow("Subtotal", money(totals.subtotal.toString()))
                        InfoRow("Descuento", money(totals.discount.toString()))
                        totals.taxes.forEach { InfoRow("IVA ${it.rate.label} (base ${money(it.base.toString())})", money(it.amount.toString())) }
                        Text("Total ${money(totals.total.toString())}", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
            Picker("Forma de pago", PaymentMethods.LABELS.keys.toList(), method, { "$it · ${PaymentMethods.LABELS.getValue(it)}" }, { method = it ?: "01" })
            Text("Catálogo de formas de pago pendiente de validación con la ficha técnica vigente del SRI.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(enabled = canEmit, modifier = Modifier.fillMaxWidth(), onClick = {
                val t = totals ?: return@Button
                val request = EmitInvoiceRequest(
                    emissionPointId = point!!.id,
                    issueDate = ecuadorToday(),
                    buyer = Buyer(idType, buyerId.trim(), buyerName.trim(), buyerAddress.trim().ifBlank { null }, buyerEmail.ifBlank { null }),
                    lines = lines.map { it.toLine() },
                    payments = listOf(InvoicePayment(method, t.total.toString())),
                )
                // Misma solicitud ⇒ misma clave (reintento seguro); contenido distinto ⇒ clave nueva.
                val key = attempt?.takeIf { it.first == request }?.second ?: newIdempotencyKey()
                attempt = request to key
                busy = true; error = null
                scope.launch {
                    when (val r = api.emitInvoice(request, key)) {
                        is ApiResult.Success -> { attempt = null; onEmitted(r.value.id) }
                        is ApiResult.Failure -> error = r.error.userMessage()
                    }
                    busy = false
                }
            }) { Text(if (busy) "Emitiendo…" else "Emitir factura") }
        }
    }

    if (pickContact) ContactPicker(container, onDismiss = { pickContact = false }) { c ->
        idType = c.idType; buyerId = c.identification; buyerName = c.legalName
        buyerEmail = c.email.orEmpty(); buyerAddress = c.address.orEmpty(); pickContact = false
    }
    if (pickItem) CatalogPicker(container, onDismiss = { pickItem = false }) { item ->
        val blank = lines.singleOrNull()?.takeIf { it.code.isBlank() && it.description.isBlank() && it.price.isBlank() }
        if (blank != null) lines.remove(blank)
        lines.add(LineDraft(item.code, item.name, "1", item.unitPrice, VatRate.parse(item.vatRate) ?: VatRate.FIFTEEN))
        pickItem = false
    }
}

@Composable
private fun LineEditor(n: Int, l: LineDraft, net: String?, onRemove: (() -> Unit)?) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Línea $n · ${money(net)}", fontWeight = FontWeight.SemiBold)
                if (onRemove != null) TextButton(onClick = onRemove) { Text("Quitar") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(l.code, { l.code = it.take(25) }, label = { Text("Código") }, singleLine = true, modifier = Modifier.weight(1f))
                Picker("IVA", VatRate.entries, l.vat, { it.label }, { l.vat = it ?: VatRate.FIFTEEN }, modifier = Modifier.weight(1f))
            }
            OutlinedTextField(l.description, { l.description = it.take(300) }, label = { Text("Descripción") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(l.quantity, { l.quantity = it.trim() }, label = { Text("Cant.") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(l.price, { l.price = it.trim() }, label = { Text("Precio") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(l.discount, { l.discount = it.trim() }, label = { Text("Desc.") }, singleLine = true, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ContactPicker(container: AppContainer, onDismiss: () -> Unit, onPick: (Contact) -> Unit) {
    var q by remember { mutableStateOf("") }
    var query by remember { mutableStateOf<String?>(null) }
    val page = rememberLoader(query) { container.invoicing.contacts(query, limit = 20) }
    PickerDialog("Contactos", q, { q = it }, { query = q.trim().ifBlank { null } }, onDismiss) {
        StateBox(page.loading, page.error, empty = page.data?.items?.isEmpty() == true, onRetry = { page.reload() }) {
            page.data?.items.orEmpty().filter { it.active }.forEach { c -> GlassRow(c.legalName, c.identification, onClick = { onPick(c) }) }
        }
    }
}

@Composable
private fun CatalogPicker(container: AppContainer, onDismiss: () -> Unit, onPick: (CatalogItem) -> Unit) {
    var q by remember { mutableStateOf("") }
    var query by remember { mutableStateOf<String?>(null) }
    val page = rememberLoader(query) { container.invoicing.catalog(query, limit = 20) }
    PickerDialog("Catálogo", q, { q = it }, { query = q.trim().ifBlank { null } }, onDismiss) {
        StateBox(page.loading, page.error, empty = page.data?.items?.isEmpty() == true, onRetry = { page.reload() }) {
            page.data?.items.orEmpty().filter { it.active }.forEach { i ->
                GlassRow(i.name, "${i.code} · ${money(i.unitPrice)} · IVA ${VatRate.parse(i.vatRate)?.label ?: i.vatRate}", onClick = { onPick(i) })
            }
        }
    }
}

@Composable
private fun PickerDialog(title: String, q: String, onQ: (String) -> Unit, onSearch: () -> Unit, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(q, onQ, label = { Text("Buscar") }, singleLine = true, modifier = Modifier.weight(1f))
                    Button(onClick = onSearch) { Text("Buscar") }
                }
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) { content() }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

