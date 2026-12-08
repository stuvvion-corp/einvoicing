package org.stuvvion.einvoicing.document.adapter.output.xml

import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.document.application.port.output.XsdValidator
import org.stuvvion.einvoicing.document.domain.model.DocumentType
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap
import javax.xml.XMLConstants
import javax.xml.transform.stream.StreamSource
import javax.xml.validation.Schema
import javax.xml.validation.SchemaFactory

/** Valida contra los XSD oficiales empaquetados. Protegido contra XXE: sin DTD ni acceso externo. */
@Component
class XsdValidatorAdapter : XsdValidator {

    private val cache = ConcurrentHashMap<String, Schema>()

    override fun validate(xml: ByteArray, schemaVersion: String): List<String> = validate(xml, schemaVersion, DocumentType.FACTURA)

    override fun validate(xml: ByteArray, schemaVersion: String, type: DocumentType): List<String> {
        require(schemaVersion.matches(Regex("^[0-9]+\\.[0-9]+\\.[0-9]+$"))) { "versión de esquema inválida" }
        val schema = cache.computeIfAbsent("${type.code}:$schemaVersion") { load(type, schemaVersion) }
        val errors = mutableListOf<String>()
        val validator = schema.newValidator().apply {
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "")
            setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
            errorHandler = object : org.xml.sax.ErrorHandler {
                override fun warning(e: org.xml.sax.SAXParseException) {}
                override fun error(e: org.xml.sax.SAXParseException) { errors += "línea ${e.lineNumber}: ${e.message}" }
                override fun fatalError(e: org.xml.sax.SAXParseException) { errors += "línea ${e.lineNumber}: ${e.message}" }
            }
        }
        try {
            validator.validate(StreamSource(ByteArrayInputStream(xml)))
        } catch (e: org.xml.sax.SAXException) {
            if (errors.isEmpty()) errors += e.message ?: "XML no válido"
        }
        return errors.take(20)
    }

    private fun load(type: DocumentType, version: String): Schema {
        val prefix = when (type) {
            DocumentType.FACTURA -> "factura"
            DocumentType.LIQUIDACION_COMPRA -> "LiquidacionCompra"
            DocumentType.NOTA_CREDITO -> "NotaCredito"
            DocumentType.NOTA_DEBITO -> "NotaDebito"
            DocumentType.GUIA_REMISION -> "GuiaRemision"
            DocumentType.COMPROBANTE_RETENCION -> "ComprobanteRetencion"
        }
        val name = "${prefix}_V$version.xsd"
        val url = javaClass.getResource("/sri/xsd/$name") ?: error("XSD no empaquetado: $name")
        val f = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI).apply {
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            // El XSD importa xmldsig por ruta relativa dentro del classpath (empaquetado junto a él).
            setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "jar,file")
        }
        return f.newSchema(url)
    }
}
