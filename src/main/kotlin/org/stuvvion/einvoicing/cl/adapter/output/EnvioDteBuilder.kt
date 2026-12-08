package org.stuvvion.einvoicing.cl.adapter.output

/** Sobre EnvioDTE/SetDTE. El DTE ya firmado se incrusta tal cual; el SetDTE se firma aparte (DsigSigner con parentTag=EnvioDTE). POR VALIDAR. */
object EnvioDteBuilder {
    fun build(rutEmisor: String, rutEnvia: String, rutReceptor: String = "60803000-K", resolutionDate: String, resolutionNumber: Int, signedDtes: List<String>, typeCounts: Map<Int, Int>, tmst: String): String {
        val sb = StringBuilder(8192)
        sb.append("<EnvioDTE xmlns=\"http://www.sii.cl/SiiDte\" version=\"1.0\"><SetDTE ID=\"SetDoc\"><Caratula version=\"1.0\">")
        sb.append("<RutEmisor>$rutEmisor</RutEmisor><RutEnvia>$rutEnvia</RutEnvia><RutReceptor>$rutReceptor</RutReceptor>")
        sb.append("<FchResol>$resolutionDate</FchResol><NroResol>$resolutionNumber</NroResol><TmstFirmaEnv>$tmst</TmstFirmaEnv>")
        typeCounts.toSortedMap().forEach { (t, n) -> sb.append("<SubTotDTE><TpoDTE>$t</TpoDTE><NroDTE>$n</NroDTE></SubTotDTE>") }
        sb.append("</Caratula>")
        signedDtes.forEach { sb.append(it) }
        sb.append("</SetDTE></EnvioDTE>")
        return sb.toString()
    }
}
