package org.stuvvion.einvoicing.contingency

import org.springframework.context.annotation.Primary
import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.document.adapter.output.sri.SriGatewayAdapter
import org.stuvvion.einvoicing.document.application.port.output.SriAuthorization
import org.stuvvion.einvoicing.document.application.port.output.SriGateway
import org.stuvvion.einvoicing.document.application.port.output.SriReception
import org.stuvvion.einvoicing.document.domain.model.AccessKey
import org.stuvvion.einvoicing.document.domain.model.SriEnvironment

/**
 * Decorador del gateway real. Con el circuito abierto NO toca la red y responde `Uncertain`: el documento queda en
 * SUBMISSION_UNCERTAIN (nunca como rechazado) y se concilia consultando cuando el SRI vuelve (docs/11, docs/14).
 */
@Primary
@Component
class ResilientSriGateway(
    private val delegate: SriGatewayAdapter,
    private val monitor: ContingencyMonitor,
) : SriGateway {

    override suspend fun receive(env: SriEnvironment, signedXml: ByteArray): SriReception {
        if (!monitor.allow()) return SriReception.Uncertain("contingencia: SRI no disponible (circuito abierto)")
        val r = delegate.receive(env, signedXml)
        if (r is SriReception.Uncertain) monitor.onFailure() else monitor.onSuccess()
        return r
    }

    override suspend fun authorize(env: SriEnvironment, accessKey: AccessKey): SriAuthorization {
        if (!monitor.allow()) return SriAuthorization.Uncertain("contingencia: SRI no disponible (circuito abierto)")
        val r = delegate.authorize(env, accessKey)
        if (r is SriAuthorization.Uncertain) monitor.onFailure() else monitor.onSuccess()
        return r
    }
}

/**
 * Decorador del gateway real. Con el circuito abierto NO toca la red y responde `Uncertain`: el documento queda en
 * SUBMISSION_UNCERTAIN (nunca como rechazado) y se concilia consultando cuando el SRI vuelve (docs/11, docs/14).
 */
@Primary
@Component
class ResilientSriGateway(
    private val delegate: SriGatewayAdapter,
    private val monitor: ContingencyMonitor,
) : SriGateway {

    override suspend fun receive(env: SriEnvironment, signedXml: ByteArray): SriReception {
        if (!monitor.allow()) return SriReception.Uncertain("contingencia: SRI no disponible (circuito abierto)")
        val r = delegate.receive(env, signedXml)
        if (r is SriReception.Uncertain) monitor.onFailure() else monitor.onSuccess()
        return r
    }

    override suspend fun authorize(env: SriEnvironment, accessKey: AccessKey): SriAuthorization {
        if (!monitor.allow()) return SriAuthorization.Uncertain("contingencia: SRI no disponible (circuito abierto)")
        val r = delegate.authorize(env, accessKey)
        if (r is SriAuthorization.Uncertain) monitor.onFailure() else monitor.onSuccess()
        return r
    }
}