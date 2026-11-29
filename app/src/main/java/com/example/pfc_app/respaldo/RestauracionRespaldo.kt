package com.example.pfc_app.respaldo

import com.example.pfc_app.Registro
import com.example.pfc_app.datos.BaseDatosLocal
import com.example.pfc_app.datos.RepositorioAtenciones
import com.example.pfc_app.datos.RepositorioVehiculos
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Lo que la restauración necesita de la base local. */
interface AtencionesRestaurables {
    /** Ids de los documentos de la nube cuya atención ya está en el teléfono. */
    fun documentosPresentes(): Set<String>

    /** Guarda la atención del documento [idDocumento] de la cuenta [uid], con su vehículo, ya respaldada. */
    fun guardar(uid: String, idDocumento: String, atencion: AtencionDeNube)
}

sealed interface ResultadoRestauracion {
    data object SinSesion : ResultadoRestauracion

    /** [yaPresentes] ya estaban en el teléfono; [omitidas] no se pudieron leer o guardar. */
    data class Completo(val restauradas: Int, val yaPresentes: Int = 0, val omitidas: Int = 0) : ResultadoRestauracion

    /** Falló la descarga: lo ya restaurado queda guardado y el resto se reintenta más tarde. */
    data class Reintentar(val restauradas: Int, val causa: Exception) : ResultadoRestauracion

    /** La sesión cambió a mitad de camino: se detiene sin tocar la base con la otra cuenta. */
    data class SesionCambiada(val restauradas: Int) : ResultadoRestauracion
}

/**
 * Baja de la nube las atenciones de la cuenta con sesión abierta y guarda las que no están en
 * el teléfono (por ejemplo, tras reinstalar la app o borrar sus datos). No escribe en la nube:
 * cada atención restaurada queda como respaldada y con el id de su documento, así que no se
 * vuelve a subir y repetir la restauración no la duplica. Los documentos se piden por páginas
 * para no tener todas las lecturas en memoria a la vez.
 */
class RestauracionRespaldo(
    private val nube: RespaldoNube,
    private val destino: AtencionesRestaurables,
    private val uidActual: () -> String?,
    private val contextoBase: CoroutineContext = Dispatchers.IO,
    private val pagina: Int = PAGINA
) {
    suspend fun ejecutar(): ResultadoRestauracion {
        val uid = uidActual()
        if (uid == null) {
            Registro.i(Registro.NUBE, "Restauración: no hay sesión, no se baja nada")
            return ResultadoRestauracion.SinSesion
        }
        val presentes = withContext(contextoBase) { destino.documentosPresentes() }
        var restauradas = 0
        var yaPresentes = 0
        var omitidas = 0
        var ultimo: String? = null
        while (true) {
            val documentos = try {
                nube.descargar(uid, ultimo, pagina)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Registro.w(Registro.NUBE, "Restauración: falló la descarga, se reintentará ($restauradas restauradas antes)", e)
                return ResultadoRestauracion.Reintentar(restauradas, e)
            }
            for (doc in documentos) {
                ultimo = doc.id
                if (doc.id in presentes) {
                    yaPresentes++
                    continue
                }
                // Con otra sesión, la atención quedaría a nombre de la cuenta equivocada.
                if (uidActual() != uid) {
                    Registro.w(Registro.NUBE, "La sesión cambió durante la restauración: se detiene ($restauradas restauradas)")
                    return ResultadoRestauracion.SesionCambiada(restauradas)
                }
                try {
                    val atencion = DocumentoAtencion.leer(doc.campos)
                    withContext(contextoBase) { destino.guardar(uid, doc.id, atencion) }
                    restauradas++
                    Registro.i(Registro.NUBE, "Atención restaurada de ${DocumentoAtencion.ruta(uid, doc.id)}")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    omitidas++
                    Registro.e(Registro.NUBE, "Documento ${doc.id}: no se pudo restaurar (${e.message}); se omite", e)
                }
            }
            if (documentos.size < pagina) break
        }
        Registro.i(
            Registro.NUBE,
            "Restauración terminada: $restauradas restauradas, $yaPresentes ya estaban en el teléfono" +
                if (omitidas > 0) ", $omitidas omitidas" else ""
        )
        return ResultadoRestauracion.Completo(restauradas, yaPresentes, omitidas)
    }

    companion object {
        /** Documentos por página: cada uno pesa como mucho 900 KB. */
        const val PAGINA = 10
    }
}

/** La restauración sobre la base Room del teléfono: vehículo y atención en una sola transacción. */
class RestauracionRoom(
    private val base: BaseDatosLocal,
    private val atenciones: RepositorioAtenciones,
    private val vehiculos: RepositorioVehiculos,
    private val idInstalacion: () -> String
) : AtencionesRestaurables {
    override fun documentosPresentes(): Set<String> = atenciones.documentosPresentes(idInstalacion())

    override fun guardar(uid: String, idDocumento: String, atencion: AtencionDeNube) {
        base.runInTransaction {
            val idVehiculo = vehiculos.restaurar(atencion.vehiculo)
            val g = atencion.guardada
            atenciones.guardarRestaurada(
                g.atencion.copy(idVehiculo = idVehiculo),
                g.dictamen,
                g.diagnostico,
                uid,
                idDocumento,
                atencion.respaldadaEn
            )
        }
    }
}
