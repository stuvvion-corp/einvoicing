package org.stuvvion.einvoicing.document.adapter.output.xml

import org.w3c.dom.Document
import java.io.ByteArrayInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/** Parser XML endurecido (sin DTD, sin entidades externas, sin XInclude). Todo XML externo/almacenado pasa por aquí. */
object SecureXml {
    fun parse(bytes: ByteArray, namespaceAware: Boolean = true): Document {
        val f = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = namespaceAware
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            isXIncludeAware = false
            isExpandEntityReferences = false
        }
        return f.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
    }
}
