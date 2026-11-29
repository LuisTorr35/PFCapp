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
import kotlin.math.roundToLong

/**
 * Una atención leída de su documento de la nube: el vehículo (sin id local), la atención como
 * se guardó y la fecha en que se respaldó.
 */
data class AtencionDeNube(val vehiculo: Vehiculo, val guardada: AtencionGuardada, val respaldadaEn: String?)

/**
 * Arma el documento de Firestore de una atención guardada: vehículo, dictamen, diagnóstico con
 * sus parámetros desviados, códigos, modo 06 y regímenes con sus lecturas. Los nombres de los
 * campos son los de las columnas de la base local. Un parámetro no expuesto queda en null.
 * Solo usa tipos de Kotlin, para probarlo en la JVM sin Firebase.
 */
object DocumentoAtencion {
    /** Versión del formato del documento. */
    const val FORMATO = 1

    /** Límite propio, con margen bajo el 1 MiB de Firestore. */
    const val LIMITE_BYTES = 900 * 1024

    const val COLECCION_USUARIOS = "usuarios"
    const val COLECCION_ATENCIONES = "atenciones"

    /** Lo agrega RespaldoFirestore al subir: la hora del servidor (FieldValue.serverTimestamp()). */
    const val CAMPO_SUBIDA_SERVIDOR = "subida_servidor"

    /** Id fijo del documento: la instalación y el id_atencion local. */
    fun idDocumento(idInstalacion: String, idAtencion: Long): String = "$idInstalacion-$idAtencion"

    fun ruta(uid: String, idDocumento: String): String = "$COLECCION_USUARIOS/$uid/$COLECCION_ATENCIONES/$idDocumento"

    /** Tamaño en Firestore del documento tal como se sube, con la hora del servidor. */
    fun bytes(uid: String, idDocumento: String, campos: Map<String, Any?>): Int =
        TamanoFirestore.documento(ruta(uid, idDocumento), campos) + TamanoFirestore.texto(CAMPO_SUBIDA_SERVIDOR) + 8

    fun armar(guardada: AtencionGuardada, vehiculo: Vehiculo?, uid: String, idDocumento: String, respaldadaEn: String): Map<String, Any?> {
        val a = guardada.atencion
        val diagnostico = guardada.diagnostico
        return linkedMapOf(
            "formato" to FORMATO,
            "id_documento" to idDocumento,
            "id_atencion" to a.id,
            "uid" to uid,
            "fecha" to a.fecha,
            "baro_kpa" to a.baroKpa,
            "respaldada_en" to respaldadaEn,
            "vehiculo" to vehiculo?.let { v ->
                linkedMapOf(
                    "codigo" to v.codigo,
                    "marca" to v.marca,
                    "modelo" to v.modelo,
                    "anio" to v.anio,
                    "cilindros" to v.cilindros,
                    "familia_gestion" to v.familiaGestion?.texto
                )
            },
            "dictamen" to linkedMapOf(
                "resultado" to guardada.dictamen.resultado.texto,
                "observacion" to guardada.dictamen.observacion.takeUnless { it.isBlank() }
            ),
            "diagnostico" to diagnostico?.let { d ->
                linkedMapOf(
                    "clase" to d.clase,
                    "probabilidad" to d.probabilidad,
                    "version_modelo" to d.versionModelo,
                    "parametros_desviados" to d.parametrosDesviados.map { p ->
                        linkedMapOf(
                            "parametro" to p.parametro,
                            "valor" to p.valor,
                            "referencia" to p.referencia.takeUnless { it.isNaN() },
                            "direccion" to p.direccion.texto
                        )
                    }
                )
            },
            "codigos_dtc" to a.codigos.map { linkedMapOf("codigo" to it.codigo, "tipo" to it.tipo.texto) },
            "modo06" to a.contadoresModo06.map {
                linkedMapOf("cilindro" to it.cilindro, "conteo_fallo" to it.conteoActual, "conteo_promedio" to it.conteoPromedio)
            },
            "regimenes" to TipoRegimen.entries.mapNotNull { a.regimenes[it] }.map(::regimen)
        )
    }

    /**
     * Lo contrario de [armar]: la atención de un documento bajado de la nube. Firestore devuelve
     * los enteros como Long y los decimales como Double, así que todo número se lee como Number.
     * Lanza IllegalArgumentException si el documento no se puede restaurar (formato más nuevo,
     * sin vehículo, sin fecha, sin dictamen o sin regímenes).
     */
    fun leer(campos: Map<String, Any?>): AtencionDeNube {
        val formato = requireNotNull(campos.entero("formato")) { "sin formato" }
        require(formato <= FORMATO) { "formato $formato, más nuevo que el de esta versión ($FORMATO)" }

        val v = requireNotNull(campos.mapa("vehiculo")) { "sin vehículo" }
        val vehiculo = Vehiculo(
            codigo = requireNotNull(v.texto("codigo")) { "vehículo sin código" },
            marca = requireNotNull(v.texto("marca")) { "vehículo sin marca" },
            modelo = requireNotNull(v.texto("modelo")) { "vehículo sin modelo" },
            anio = requireNotNull(v.entero("anio")) { "vehículo sin año" },
            cilindros = requireNotNull(v.entero("cilindros")) { "vehículo sin cilindros" },
            familiaGestion = FamiliaGestion.desdeTexto(v.texto("familia_gestion"))
        )

        val codigos = campos.lista("codigos_dtc").map {
            CodigoDTC(requireNotNull(it.texto("codigo")) { "código sin texto" }, TipoDTC.desdeTexto(it.texto("tipo")))
        }
        val regimenes = campos.lista("regimenes").map(::leerRegimen)
        require(regimenes.isNotEmpty()) { "sin regímenes" }
        val atencion = Atencion(
            idVehiculo = 0,
            fecha = requireNotNull(campos.texto("fecha")) { "sin fecha" },
            baroKpa = campos.numero("baro_kpa"),
            codigos = codigos,
            contadoresModo06 = campos.lista("modo06").map {
                ContadorModo06(
                    cilindro = requireNotNull(it.entero("cilindro")) { "contador sin cilindro" },
                    conteoActual = it.entero("conteo_fallo"),
                    conteoPromedio = it.entero("conteo_promedio")
                )
            },
            regimenes = regimenes.associateBy { it.tipo }
        )

        val diagnostico = campos.mapa("diagnostico")?.let { d ->
            val version = requireNotNull(d.texto("version_modelo")) { "diagnóstico sin versión del modelo" }
            val clase = requireNotNull(d.texto("clase")) { "diagnóstico sin clase" }
            Diagnostico(
                clase = clase,
                nombreClase = clase,
                probabilidad = requireNotNull(d.numero("probabilidad")) { "diagnóstico sin probabilidad" },
                versionModelo = version,
                parametrosDesviados = d.lista("parametros_desviados").map { p ->
                    ParametroDesviado(
                        parametro = requireNotNull(p.texto("parametro")) { "parámetro sin nombre" },
                        valor = requireNotNull(p.numero("valor")) { "parámetro sin valor" },
                        referencia = p.numero("referencia") ?: Double.NaN,
                        direccion = Direccion.desdeTexto(p.texto("direccion")) ?: Direccion.MAYOR
                    )
                },
                codigosLeidos = codigos,
                modeloProvisional = version.contains("provisional", ignoreCase = true)
            )
        }

        val d = requireNotNull(campos.mapa("dictamen")) { "sin dictamen" }
        val resultado = requireNotNull(ResultadoDictamen.desdeTexto(d.texto("resultado"))) { "dictamen sin resultado" }
        require(resultado != ResultadoDictamen.RECHAZADA) { "dictamen rechazado" }
        val dictamen = Dictamen(
            resultado = resultado,
            reglas = emptyList(),
            observacion = d.texto("observacion").orEmpty(),
            faltanParametrosModelo = diagnostico == null
        )

        return AtencionDeNube(vehiculo, AtencionGuardada(atencion, dictamen, diagnostico), campos.texto("respaldada_en"))
    }

    private fun leerRegimen(r: Map<*, *>): Regimen = Regimen(
        tipo = TipoRegimen.valueOf(requireNotNull(r.texto("tipo")) { "régimen sin tipo" }),
        lecturas = r.lista("lecturas").map { l ->
            Lectura(
                instante = requireNotNull(l.numero("instante")) { "lectura sin instante" },
                rpm = l.numero("rpm"),
                tempRefrigerante = l.numero("temp_refrigerante"),
                stft = l.numero("stft"),
                ltft = l.numero("ltft"),
                cargaCalculada = l.numero("carga_calculada"),
                avanceEncendido = l.numero("avance_encendido"),
                maf = l.numero("maf"),
                map = l.numero("map"),
                velocidad = l.numero("velocidad")
            )
        },
        muestrasUtiles = r.entero("muestras_utiles") ?: 0,
        descartadasTransitorio = r.entero("descartadas_transitorio") ?: 0,
        descartadasTecho = r.entero("descartadas_techo") ?: 0,
        frecuenciaHz = r.numero("frecuencia_hz") ?: 0.0
    )

    private fun Map<*, *>.texto(campo: String): String? = this[campo] as? String

    private fun Map<*, *>.numero(campo: String): Double? = (this[campo] as? Number)?.toDouble()

    private fun Map<*, *>.entero(campo: String): Int? = (this[campo] as? Number)?.toInt()

    private fun Map<*, *>.mapa(campo: String): Map<*, *>? = this[campo] as? Map<*, *>

    private fun Map<*, *>.lista(campo: String): List<Map<*, *>> = (this[campo] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()

    private fun regimen(r: Regimen): Map<String, Any?> = linkedMapOf(
        "tipo" to r.tipo.name,
        "muestras_utiles" to r.muestrasUtiles,
        "descartadas_transitorio" to r.descartadasTransitorio,
        "descartadas_techo" to r.descartadasTecho,
        "frecuencia_hz" to r.frecuenciaHz,
        "lecturas" to r.lecturas.map(::lectura)
    )

    private fun lectura(l: Lectura): Map<String, Any?> = linkedMapOf(
        "instante" to l.instante,
        "rpm" to l.rpm,
        "temp_refrigerante" to l.tempRefrigerante,
        "stft" to l.stft,
        "ltft" to l.ltft,
        "carga_calculada" to l.cargaCalculada,
        "avance_encendido" to l.avanceEncendido,
        "maf" to l.maf,
        "map" to l.map,
        // Como en la base local: la velocidad del PID 0x0D es un entero en km/h.
        "velocidad" to l.velocidad?.roundToLong()
    )
}
