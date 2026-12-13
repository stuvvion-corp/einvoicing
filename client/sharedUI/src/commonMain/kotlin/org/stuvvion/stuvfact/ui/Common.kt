package org.stuvvion.stuvfact.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.stuvvion.stuvfact.core.http.ApiResult
import org.stuvvion.stuvfact.core.http.userMessage

// ---------- Carga de datos ----------

/** Recurso único con recarga. `key` cambia ⇒ recarga automática; `null` en `block` ⇒ sin consulta. */
@Stable
class Loader<T>(private val scope: CoroutineScope, private val block: suspend () -> ApiResult<T>?) {
    var data by mutableStateOf<T?>(null); private set
    var loading by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    private var job = 0

    fun reload() {
        val id = ++job
        scope.launch {
            loading = true; error = null
            when (val r = block()) {
                null -> { data = null }
                is ApiResult.Success -> if (id == job) data = r.value
                is ApiResult.Failure -> if (id == job) { data = null; error = r.error.userMessage() }
            }
            if (id == job) loading = false
        }
    }
}

@Composable
fun <T> rememberLoader(key: Any?, block: suspend () -> ApiResult<T>?): Loader<T> {
    val scope = rememberCoroutineScope()
    val loader = remember(key) { Loader(scope, block) }
    LaunchedEffect(loader) { loader.reload() }
    return loader
}

// ---------- Componentes ----------

@Composable
fun Screen(title: String, subtitle: String? = null, actions: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall)
        actions()
        content()
    }
}

@Composable
fun StateBox(loading: Boolean, error: String?, empty: Boolean = false, emptyText: String = "Sin resultados", onRetry: () -> Unit, content: @Composable () -> Unit) {
    when {
        loading -> CircularProgressIndicator()
        error != null -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(error, color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = onRetry) { Text("Reintentar") }
        }
        empty -> Text(emptyText, style = MaterialTheme.typography.bodyMedium)
        else -> content()
    }
}

@Composable
fun Row2(content: @Composable () -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }

/** Selector desplegable genérico. */
@Composable
fun <T> Picker(label: String, options: List<T>, selected: T?, text: (T) -> String, onSelect: (T?) -> Unit, allowClear: String? = null, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Column(modifier) {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { Text(selected?.let(text) ?: label) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (allowClear != null) DropdownMenuItem(text = { Text(allowClear) }, onClick = { onSelect(null); open = false })
            options.forEach { o -> DropdownMenuItem(text = { Text(text(o)) }, onClick = { onSelect(o); open = false }) }
        }
    }
}

/** Confirmación explícita para operaciones sensibles. `action` devuelve el mensaje de error o null si tuvo éxito. */
@Composable
fun ConfirmDialog(title: String, message: String, confirmLabel: String, onDismiss: () -> Unit, action: suspend () -> String?) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(title) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(message); error?.let { Text(it, color = MaterialTheme.colorScheme.error) } } },
        confirmButton = {
            Button(enabled = !busy, onClick = { busy = true; scope.launch { error = action(); busy = false; if (error == null) onDismiss() } }) { Text(if (busy) "Procesando…" else confirmLabel) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Diálogo con formulario; `submit` devuelve el mensaje de error o null. */
@Composable
fun FormDialog(title: String, submitLabel: String, canSubmit: Boolean, onDismiss: () -> Unit, submit: suspend () -> String?, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(title) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) { content(); error?.let { Text(it, color = MaterialTheme.colorScheme.error) } } },
        confirmButton = {
            Button(enabled = canSubmit && !busy, onClick = { busy = true; scope.launch { error = submit(); busy = false; if (error == null) onDismiss() } }) { Text(if (busy) "Guardando…" else submitLabel) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Convierte ApiResult en mensaje de error (null = éxito). */
fun ApiResult<*>.errorOrNull(): String? = (this as? ApiResult.Failure)?.error?.userMessage()

@Composable
fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall); Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

// ---------- Formato ----------

/** Importes del backend (BigDecimal serializado); se muestran con 2 decimales y USD (moneda de curso legal en Ecuador). */
fun money(amount: String?): String {
    if (amount.isNullOrBlank()) return "—"
    val v = amount.toDoubleOrNull() ?: return amount
    val cents = kotlin.math.round(v * 100).toLong()
    val a = kotlin.math.abs(cents)
    return "${if (cents < 0) "-" else ""}$${a / 100}.${(a % 100).toString().padStart(2, '0')}"
}
fun day(iso: String?): String = iso?.take(10) ?: "—"
fun dateTime(iso: String?): String = iso?.replace('T', ' ')?.take(16) ?: "—"
fun num(v: Double): String = if (v == v.toLong().toDouble()) v.toLong().toString() else v.toString()

fun statusLabel(s: String): String = when (s) {
    "VALIDATING" -> "Validando"; "VALIDATION_FAILED" -> "Datos inválidos"; "GENERATED" -> "Generado"; "SIGNED" -> "Firmado"
    "SUBMITTING" -> "Enviando"; "SUBMISSION_UNCERTAIN" -> "Envío incierto"; "SUBMITTED" -> "Recibido por el SRI"; "PROCESSING" -> "En proceso SRI"
    "AUTHORIZED" -> "Autorizado"; "NOT_AUTHORIZED" -> "No autorizado"; "RETURNED" -> "Devuelto"; "FAILED" -> "Fallido"
    "REQUESTED" -> "Solicitada"; "FILED_IN_SRI" -> "Presentada en SRI"; "CONFIRMED" -> "Confirmada"; "REJECTED" -> "Rechazada"
    "EXPIRED" -> "Vencida"; "CANCELLED" -> "Cancelada"; "NORMAL" -> "Normal"; "CONTINGENCY" -> "Contingencia"
    else -> s
}
