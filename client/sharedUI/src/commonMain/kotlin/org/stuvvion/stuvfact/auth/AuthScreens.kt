package org.stuvvion.stuvfact.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.stuvvion.stuvfact.core.auth.AuthException
import org.stuvvion.stuvfact.di.AppContainer
import org.stuvvion.stuvfact.ui.GlassCard

private enum class Mode { LOGIN, FORGOT, RESET }

/**
 * Inicio de sesión contra Management (realm de clientes): este producto no autentica. Las contraseñas nunca se registran ni se guardan.
 * El registro de organizaciones, planes y usuarios se gestiona en Management.
 */
@Composable
fun AuthFlow(container: AppContainer, initialMessage: String?, productName: String) {
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(Mode.LOGIN) }
    var info by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf(initialMessage) }
    var busy by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }

    fun go(next: Mode) { mode = next; error = null; info = null; password = ""; token = "" }

    /** Management responde de forma genérica: solo se muestran errores de transporte o validación. */
    fun call(onOk: () -> Unit, block: suspend () -> Unit) {
        if (busy) return
        busy = true; error = null; info = null
        scope.launch {
            try { block(); onOk() }
            catch (e: CancellationException) { throw e }
            catch (e: AuthException) {
                error = when {
                    e.status == 0 -> "No se puede conectar con el servidor. Revisa tu conexión."
                    e.isRateLimited -> "Demasiados intentos. Espera un momento e inténtalo de nuevo."
                    else -> e.message
                }
            }
            catch (e: Exception) { error = "Algo salió mal. Inténtalo de nuevo." }
            busy = false
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("STUVVION", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                Text(
                    when (mode) { Mode.LOGIN -> productName; Mode.FORGOT -> "Recuperar contraseña"; Mode.RESET -> "Nueva contraseña" },
                    style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
                )
                if (mode == Mode.LOGIN) {
                    Text("Usa tu cuenta STUVVION", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                info?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium) }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }

                when (mode) {
                    Mode.LOGIN -> {
                        Field("Correo", email, { email = it }, KeyboardType.Email)
                        Field("Contraseña", password, { password = it }, KeyboardType.Password, secret = true)
                        Spacer(Modifier.height(4.dp))
                        Button(
                            onClick = { error = null; scope.launch { container.session.signIn(email, password); password = "" } },
                            enabled = email.isNotBlank() && password.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth().height(52.dp), shape = CircleShape,
                        ) { Text("Iniciar sesión") }
                        TextButton(onClick = { go(Mode.FORGOT) }) { Text("¿Olvidaste tu contraseña?") }
                    }
                    Mode.FORGOT -> {
                        Text("Te enviaremos un enlace si el correo está registrado.", style = MaterialTheme.typography.bodyMedium)
                        Field("Correo", email, { email = it }, KeyboardType.Email)
                        Button(
                            onClick = { call({ info = "Revisa tu correo."; mode = Mode.RESET }) { container.auth.forgotPassword(email) } },
                            enabled = email.isNotBlank() && !busy, modifier = Modifier.fillMaxWidth().height(48.dp), shape = CircleShape,
                        ) { Text("Enviar enlace") }
                        TextButton(onClick = { go(Mode.RESET) }) { Text("Ya tengo un código") }
                        TextButton(onClick = { go(Mode.LOGIN) }) { Text("Volver") }
                    }
                    Mode.RESET -> {
                        Field("Código del correo", token, { token = it }, KeyboardType.Text)
                        Field("Nueva contraseña", password, { password = it }, KeyboardType.Password, secret = true)
                        Text("Mínimo 12 caracteres.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(
                            onClick = { call({ go(Mode.LOGIN); info = "Contraseña actualizada. Inicia sesión." }) { container.auth.resetPassword(token, password) } },
                            enabled = token.isNotBlank() && password.length >= 12 && !busy, modifier = Modifier.fillMaxWidth().height(48.dp), shape = CircleShape,
                        ) { Text("Cambiar contraseña") }
                        TextButton(onClick = { go(Mode.LOGIN) }) { Text("Volver") }
                    }
                }
            }
        }
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, type: KeyboardType, secret: Boolean = false) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = type),
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        modifier = Modifier.fillMaxWidth(),
    )
}
