package com.example.pfc_app.respaldo

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.pfc_app.PfcApp
import com.example.pfc_app.Registro
import java.util.concurrent.TimeUnit

/**
 * Trabajo único de WorkManager que restaura en el teléfono las atenciones respaldadas de la
 * cuenta con sesión abierta. Solo corre con red; si la descarga falla, se reintenta con espera
 * exponencial. Se encola al iniciar sesión.
 */
class TrabajoRestauracion(contexto: Context, parametros: WorkerParameters) : CoroutineWorker(contexto, parametros) {
    override suspend fun doWork(): Result {
        val contenedor = (applicationContext as PfcApp).contenedor
        Registro.i(Registro.NUBE, "Trabajo de restauración: intento ${runAttemptCount + 1}, con red")
        val r = contenedor.restauracionRespaldo().ejecutar()
        val restauradas = when (r) {
            ResultadoRestauracion.SinSesion -> 0
            is ResultadoRestauracion.Completo -> r.restauradas
            is ResultadoRestauracion.Reintentar -> r.restauradas
            is ResultadoRestauracion.SesionCambiada -> r.restauradas
        }
        if (restauradas > 0) contenedor.avisarRestauracion(restauradas)
        return if (r is ResultadoRestauracion.Reintentar) Result.retry() else Result.success(workDataOf(RESTAURADAS to restauradas))
    }

    companion object {
        const val NOMBRE_UNICO = "restauracion_atenciones"
        const val RESTAURADAS = "restauradas"
        const val ESPERA_INICIAL_S = 30L

        fun solicitud(): OneTimeWorkRequest = OneTimeWorkRequestBuilder<TrabajoRestauracion>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, ESPERA_INICIAL_S, TimeUnit.SECONDS)
            .build()

        /**
         * APPEND_OR_REPLACE: si hay una restauración en curso (quizá de la cuenta anterior, que se
         * detiene al notar el cambio de sesión), esta corre después y baja las de la cuenta actual.
         */
        fun encolar(contexto: Context) {
            WorkManager.getInstance(contexto).enqueueUniqueWork(NOMBRE_UNICO, ExistingWorkPolicy.APPEND_OR_REPLACE, solicitud())
            Registro.i(Registro.NUBE, "Restauración encolada (trabajo único, espera la red)")
        }
    }
}
