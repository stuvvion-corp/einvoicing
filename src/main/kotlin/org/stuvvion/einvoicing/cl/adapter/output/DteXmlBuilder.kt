package org.stuvvion.einvoicing.cl.adapter.output

import org.stuvvion.einvoicing.cl.domain.*
import java.security.Signature
import java.time.LocalDateTime
import java.util.Base64

/**
 * Construye <DTE> con TED (timbre) firmado con la clave del CAF. POR VALIDAR contra DTE_v10.xsd (el SII no era accesible
 * desde el entorno de desarrollo): el orden de elementos sigue el esquema publicado, pero nunca se validó contra el XSD real.
 */
object DteXmlBuilder {
    fun build(d: DteData, caf: Caf, t: DteTotals, now: LocalDateTime): String {
        require(caf.tipoDte == d.type.code && caf.covers(d.folio)) { "el CAF no cubre el folio/tipo" }
        val ted = ted(d, caf, t, now)
        val sb = StringBuilder(4096)
        // xmlns en <DTE>: la firma del DTE se calcula sobre el elemento aislado y debe coincidir al incrustarlo en EnvioDTE (C14N inclusiva).
        sb.append("<DTE xmlns=\"http://www.sii.cl/SiiDte\" version=\"1.0\"><Documento ID=\"F${d.folio}T${d.type.code}\"><Encabezado><IdDoc>")
        sb.append("<TipoDTE>${d.type.code}</TipoDTE><Folio>${d.folio}</Folio><FchEmis>${d.issueDate}</FchEmis>")
        d.transport?.let { sb.append("<IndTraslado>${it.indTraslado}</IndTraslado>") }
        sb.append("</IdDoc>")
        sb.append("<Emisor><RUTEmisor>${d.issuer.rut}</RUTEmisor><RznSoc>${x(d.issuer.legalName)}</RznSoc><GiroEmis>${x(d.issuer.giro)}</GiroEmis>")
        sb.append("<Acteco>${d.issuer.acteco}</Acteco><DirOrigen>${x(d.issuer.address)}</DirOrigen><CmnaOrigen>${x(d.issuer.comuna)}</CmnaOrigen></Emisor>")
        sb.append("<Receptor><RUTRecep>${d.receiver.rut}</RUTRecep><RznSocRecep>${x(d.receiver.name)}</RznSocRecep>")
        d.receiver.giro?.let { sb.append("<GiroRecep>${x(it)}</GiroRecep>") }
        d.receiver.address?.let { sb.append("<DirRecep>${x(it)}</DirRecep>") }
        d.receiver.comuna?.let { sb.append("<CmnaRecep>${x(it)}</CmnaRecep>") }
        sb.append("</Receptor>")
        d.transport?.let { tr ->
            sb.append("<Transporte>")
            tr.patente?.let { sb.append("<Patente>${x(it.take(8))}</Patente>") }
            tr.rutTransporte?.let { sb.append("<RUTTrans>$it</RUTTrans>") }
            if (tr.rutChofer != null || tr.nombreChofer != null) {
                sb.append("<Chofer>"); tr.rutChofer?.let { sb.append("<RUTChofer>$it</RUTChofer>") }; tr.nombreChofer?.let { sb.append("<NombreChofer>${x(it.take(30))}</NombreChofer>") }; sb.append("</Chofer>")
            }
            tr.dirDest?.let { sb.append("<DirDest>${x(it.take(70))}</DirDest>") }
            tr.cmnaDest?.let { sb.append("<CmnaDest>${x(it.take(20))}</CmnaDest>") }
            sb.append("</Transporte>")
        }
        sb.append("<Totales>")
        if (t.net > 0) sb.append("<MntNeto>${t.net}</MntNeto>")
        if (t.exempt > 0) sb.append("<MntExe>${t.exempt}</MntExe>")
        if (t.net > 0) sb.append("<TasaIVA>19</TasaIVA><IVA>${t.vat}</IVA>")
        sb.append("<MntTotal>${t.total}</MntTotal></Totales></Encabezado>")
        d.lines.forEachIndexed { i, l ->
            sb.append("<Detalle><NroLinDet>${i + 1}</NroLinDet>")
            if (l.exempt || d.type == DteType.FACTURA_EXENTA) sb.append("<IndExe>1</IndExe>")
            sb.append("<NmbItem>${x(l.name.take(80))}</NmbItem><QtyItem>${l.quantity.stripTrailingZeros().toPlainString()}</QtyItem>")
            sb.append("<PrcItem>${l.unitPrice.stripTrailingZeros().toPlainString()}</PrcItem><MontoItem>${t.lineAmounts[i]}</MontoItem></Detalle>")
        }
        d.references.forEachIndexed { i, r ->
            sb.append("<Referencia><NroLinRef>${i + 1}</NroLinRef><TpoDocRef>${r.tpoDocRef}</TpoDocRef><FolioRef>${x(r.folioRef.take(18))}</FolioRef><FchRef>${r.fchRef}</FchRef>")
            r.codRef?.let { sb.append("<CodRef>$it</CodRef>") }
            r.razonRef?.let { sb.append("<RazonRef>${x(it.take(90))}</RazonRef>") }
            sb.append("</Referencia>")
        }
        sb.append(ted).append("<TmstFirma>${now.withNano(0)}</TmstFirma></Documento></DTE>")
        return sb.toString()
    }

    private fun ted(d: DteData, caf: Caf, t: DteTotals, now: LocalDateTime): String {
        val dd = "<DD><RE>${d.issuer.rut}</RE><TD>${d.type.code}</TD><F>${d.folio}</F><FE>${d.issueDate}</FE>" +
                "<RR>${d.receiver.rut}</RR><RSR>${x(d.receiver.name.take(40))}</RSR><MNT>${t.total}</MNT>" +
                "<IT1>${x(d.lines.first().name.take(40))}</IT1>${caf.rawCafXml}<TSTED>${now.withNano(0)}</TSTED></DD>"
        // FRMT: SHA1withRSA sobre <DD> en ISO-8859-1 con la clave privada del CAF
        val sig = Signature.getInstance("SHA1withRSA").apply { initSign(caf.privateKey); update(dd.toByteArray(Charsets.ISO_8859_1)) }.sign()
        return "<TED version=\"1.0\">$dd<FRMT algoritmo=\"SHA1withRSA\">${Base64.getEncoder().encodeToString(sig)}</FRMT></TED>"
    }

    private fun x(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
