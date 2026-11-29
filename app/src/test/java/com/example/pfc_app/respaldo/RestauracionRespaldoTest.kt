package com.example.pfc_app.respaldo

import com.example.pfc_app.datos.AtencionGuardada
import com.example.pfc_app.modelos.Atencion
import com.example.pfc_app.modelos.CodigoDTC
import com.example.pfc_app.modelos.ContadorModo06
import com.example.pfc_app.modelos.Diagnostico
import com.example.pfc_app.modelos.Dictamen
import com.example.pfc_app.modelos.Direccion
import com.example.pfc_app.modelos.FamiliaGestion
import com.example.pfc_app.modelos.Lectura
import com.example.pfc_app.modelos.ParametroDesviado
import com.example.pfc_app.modelos.Regimen
import com.example.pfc_app.modelos.ResultadoDictamen
import com.example.pfc_app.modelos.TipoDTC
import com.example.pfc_app.modelos.TipoRegimen
import com.example.pfc_app.modelos.Vehiculo
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * La restauración que corre TrabajoRestauracion, con una nube y una base falsas: baja lo que
 * falta en el teléfono, no duplica, no escribe en la nube, reintenta y respeta la sesión.
 */
class RestauracionRespaldoTest {
    private val vehiculo = Vehiculo(1, "VEH-001", "Hyundai", "Tucson", 2011, 4, FamiliaGestion.MAF)

    /** Una atención como la lee la base, con o sin diagnóstico. */
    private fun guardada(id: Long, conDiagnostico: Boolean = true): AtencionGuardada {
        val codigos = listOf(CodigoDTC("P0301", TipoDTC.ALMACENADO), CodigoDTC("P0171", TipoDTC.PENDIENTE))
        val lecturas = List(3) { i ->
            Lectura(instante = i * 0.4, rpm = 812.25, tempRefrigerante = 90.0, stft = 4.7, ltft = -2.3, cargaCalculada = 30.0,
                avanceEncendido = 8.5, maf = 3.1, map = null, velocidad = 0.0)
        }
        val atencion = Atencion(
            id = id,
            idVehiculo = vehiculo.id,
            fecha = "2026-10-2${id}T10:30:00",
            baroKpa = 76.0,
            codigos = codigos,
            contadoresModo06 = listOf(ContadorModo06(1, 12, 9), ContadorModo06(2, null, 0)),
            regimenes = listOf(
                Regimen(tipo = TipoRegimen.R2, lecturas = lecturas, muestrasUtiles = 3, descartadasTransitorio = 1, frecuenciaHz = 2.5),
                Regimen(tipo = TipoRegimen.R3, lecturas = lecturas, muestrasUtiles = 3, descartadasTecho = 2, frecuenciaHz = 2.4)
            ).associateBy { it.tipo }
        )
        val diagnostico = Diagnostico(
            clase = "C1",
            nombreClase = "C1",
            probabilidad = 0.72,
            versionModelo = "0.2.0-provisional",
            parametrosDesviados = listOf(
                ParametroDesviado("stft_r2_media", 4.7, 0.5, Direccion.MAYOR),
                ParametroDesviado("maf_r2_media", 3.1, Double.NaN, Direccion.MENOR)
            ),
            codigosLeidos = codigos,
            modeloProvisional = true
        ).takeIf { conDiagnostico }
        val dictamen = Dictamen(ResultadoDictamen.PARCIAL, emptyList(), observacion = "Falta R1", faltanParametrosModelo = diagnostico == null)
        return AtencionGuardada(atencion, dictamen, diagnostico)
    }

    private fun documento(id: String, g: AtencionGuardada, uid: String = "A") =
        DocumentoAtencion.armar(g, vehiculo, uid, id, "2026-10-21T10:00:00")

    /** Nube en memoria, solo de lectura: cualquier escritura hace fallar la prueba. */
    private class NubeFalsa : RespaldoNube {
        val documentos = sortedMapOf<String, Map<String, Any?>>()
        var descargas = 0
        var fallosPendientes = 0

        /** Se ejecuta antes de entregar cada página. */
        var alDescargar: () -> Unit = {}

        fun poner(uid: String, id: String, campos: Map<String, Any?>) {
            documentos[DocumentoAtencion.ruta(uid, id)] = campos
        }

        override suspend fun subir(uid: String, idDocumento: String, documento: Map<String, Any?>): Unit =
            throw AssertionError("La restauración no debe escribir en la nube")

        override suspend fun listarIds(uid: String): List<String> =
            documentos.keys.filter { it.startsWith("usuarios/$uid/") }.map { it.substringAfterLast('/') }

        override suspend fun descargar(uid: String, despuesDe: String?, limite: Int): List<DocumentoRespaldo> {
            alDescargar()
            if (fallosPendientes > 0) {
                fallosPendientes--
                throw IllegalStateException("UNAVAILABLE: sin respuesta del servidor")
            }
            descargas++
            return listarIds(uid).filter { despuesDe == null || it > despuesDe }.take(limite)
                .map { DocumentoRespaldo(it, documentos.getValue(DocumentoAtencion.ruta(uid, it))) }
        }
    }

    /** Base local en memoria: documento → (uid, atención). [propios] son los de atenciones guardadas aquí. */
    private class BaseFalsa(val propios: Set<String> = emptySet()) : AtencionesRestaurables {
        val restauradas = linkedMapOf<String, Pair<String, AtencionDeNube>>()

        override fun documentosPresentes(): Set<String> = propios + restauradas.keys

        override fun guardar(uid: String, idDocumento: String, atencion: AtencionDeNube) {
            check(idDocumento !in restauradas) { "Documento $idDocumento restaurado dos veces" }
            restauradas[idDocumento] = uid to atencion
        }
    }

    private fun restauracion(nube: NubeFalsa, base: BaseFalsa, pagina: Int = 2, uid: () -> String?) =
        RestauracionRespaldo(nube, base, uid, EmptyCoroutineContext, pagina)

    @Test
    fun elDocumentoSeLeeComoSeArmo() {
        val g = guardada(1)
        val leida = DocumentoAtencion.leer(documento("inst-1", g))

        assertEquals(vehiculo.copy(id = 0), leida.vehiculo)
        assertEquals("2026-10-21T10:00:00", leida.respaldadaEn)
        // El id local y el del vehículo se asignan al guardar; lo demás vuelve igual.
        assertEquals(g.atencion.copy(id = 0, idVehiculo = 0), leida.guardada.atencion)
        assertEquals(g.dictamen, leida.guardada.dictamen)
        assertEquals(g.diagnostico, leida.guardada.diagnostico)
    }

    @Test
    fun sinDiagnosticoVuelveSinDiagnostico() {
        val leida = DocumentoAtencion.leer(documento("inst-2", guardada(2, conDiagnostico = false)))
        assertNull(leida.guardada.diagnostico)
        assertTrue(leida.guardada.dictamen.faltanParametrosModelo)
    }

    @Test
    fun leeLosNumerosComoLosDevuelveFirestore() {
        // Firestore devuelve Long donde se subió un Int.
        fun comoFirestore(v: Any?): Any? = when (v) {
            is Int -> v.toLong()
            is Map<*, *> -> v.mapValues { comoFirestore(it.value) }
            is List<*> -> v.map(::comoFirestore)
            else -> v
        }
        val g = guardada(3)
        @Suppress("UNCHECKED_CAST")
        val campos = comoFirestore(documento("inst-3", g)) as Map<String, Any?>
        assertEquals(g.atencion.copy(id = 0, idVehiculo = 0), DocumentoAtencion.leer(campos).guardada.atencion)
    }

    @Test
    fun restauraTodoEnUnTelefonoVacioSinEscribirEnLaNube() = runTest {
        val nube = NubeFalsa()
        for (i in 1L..5L) nube.poner("A", "vieja-$i", documento("vieja-$i", guardada(i)))
        nube.poner("B", "otra-1", documento("otra-1", guardada(1), "B"))
        val base = BaseFalsa()

        val r = restauracion(nube, base) { "A" }.ejecutar()

        assertEquals(ResultadoRestauracion.Completo(restauradas = 5), r)
        assertEquals((1..5).map { "vieja-$it" }, base.restauradas.keys.toList())
        assertTrue("Todas quedan a nombre de la cuenta con sesión", base.restauradas.values.all { it.first == "A" })
        assertEquals("La nube queda como estaba", 6, nube.documentos.size)
        assertEquals("5 documentos en páginas de 2", 3, nube.descargas)
    }

    @Test
    fun repetirLaRestauracionNoDuplica() = runTest {
        val nube = NubeFalsa()
        for (i in 1L..4L) nube.poner("A", "vieja-$i", documento("vieja-$i", guardada(i)))
        val base = BaseFalsa()

        assertEquals(ResultadoRestauracion.Completo(4), restauracion(nube, base) { "A" }.ejecutar())
        assertEquals(ResultadoRestauracion.Completo(0, yaPresentes = 4), restauracion(nube, base) { "A" }.ejecutar())
        assertEquals(4, base.restauradas.size)
    }

    @Test
    fun noRestauraLasAtencionesGuardadasEnEsteTelefono() = runTest {
        val nube = NubeFalsa()
        nube.poner("A", "inst-1", documento("inst-1", guardada(1)))
        nube.poner("A", "inst-2", documento("inst-2", guardada(2)))
        nube.poner("A", "vieja-7", documento("vieja-7", guardada(7)))
        val base = BaseFalsa(propios = setOf("inst-1", "inst-2"))

        val r = restauracion(nube, base) { "A" }.ejecutar()

        assertEquals(ResultadoRestauracion.Completo(1, yaPresentes = 2), r)
        assertEquals(listOf("vieja-7"), base.restauradas.keys.toList())
    }

    @Test
    fun siFallaLaDescargaReintentaYConservaLoRestaurado() = runTest {
        val nube = NubeFalsa()
        for (i in 1L..4L) nube.poner("A", "vieja-$i", documento("vieja-$i", guardada(i)))
        val base = BaseFalsa()
        // La primera página llega y la segunda falla.
        nube.alDescargar = { if (nube.descargas == 1 && base.restauradas.size == 2) nube.fallosPendientes = 1 }

        val r = restauracion(nube, base) { "A" }.ejecutar()
        assertTrue(r is ResultadoRestauracion.Reintentar)
        assertEquals(2, (r as ResultadoRestauracion.Reintentar).restauradas)
        assertEquals(2, base.restauradas.size)

        nube.alDescargar = {}
        assertEquals(ResultadoRestauracion.Completo(2, yaPresentes = 2), restauracion(nube, base) { "A" }.ejecutar())
        assertEquals(4, base.restauradas.size)
    }

    @Test
    fun unDocumentoIlegibleSeOmiteYElRestoSeRestaura() = runTest {
        val nube = NubeFalsa()
        nube.poner("A", "vieja-1", documento("vieja-1", guardada(1)))
        nube.poner("A", "vieja-2", documento("vieja-2", guardada(2)) + ("formato" to DocumentoAtencion.FORMATO + 1))
        nube.poner("A", "vieja-3", documento("vieja-3", guardada(3)) + ("vehiculo" to null))
        nube.poner("A", "vieja-4", documento("vieja-4", guardada(4)))
        val base = BaseFalsa()

        val r = restauracion(nube, base) { "A" }.ejecutar()

        assertEquals(ResultadoRestauracion.Completo(2, omitidas = 2), r)
        assertEquals(listOf("vieja-1", "vieja-4"), base.restauradas.keys.toList())
    }

    @Test
    fun sinSesionNoBajaNada() = runTest {
        val nube = NubeFalsa()
        nube.poner("A", "vieja-1", documento("vieja-1", guardada(1)))
        val base = BaseFalsa()

        assertEquals(ResultadoRestauracion.SinSesion, restauracion(nube, base) { null }.ejecutar())
        assertEquals(0, nube.descargas)
        assertTrue(base.restauradas.isEmpty())
    }

    @Test
    fun siLaSesionCambiaSeDetiene() = runTest {
        val nube = NubeFalsa()
        for (i in 1L..4L) nube.poner("A", "vieja-$i", documento("vieja-$i", guardada(i)))
        val base = BaseFalsa()
        var sesion: String? = "A"
        // La cuenta cambia cuando llega la segunda página.
        nube.alDescargar = { if (nube.descargas == 1) sesion = "B" }

        val r = restauracion(nube, base) { sesion }.ejecutar()

        assertEquals(ResultadoRestauracion.SesionCambiada(2), r)
        assertEquals(listOf("vieja-1", "vieja-2"), base.restauradas.keys.toList())
    }
}
