# Registro de cambios

Aquí se anota qué cambió en cada versión de la app. Las versiones siguen el esquema MAYOR.MENOR.PARCHE y cada una tiene su etiqueta en Git (`v1.0.0`, `v1.1.0`, ...) sobre el commit de `main` que la integra. Las etiquetas se crearon el 22 de noviembre de 2026, al ordenar las versiones; la fecha de cada versión es la de su integración a `main`.

## 1.2.0 (29 de noviembre de 2026)

Restauración del respaldo: reinstalar la app o borrar sus datos ya no deja el historial vacío. Probada en el teléfono con la cuenta de prueba y el proyecto real de Firebase.

- Restauración: al iniciar sesión, la app baja de Cloud Firestore las atenciones respaldadas de la cuenta que no están en el teléfono (app reinstalada o datos borrados) y las guarda con su vehículo, dictamen y diagnóstico. Espera la red y reintenta, como el respaldo. No escribe en la nube y repetirla no duplica.
- Base de datos: versión 4 del esquema, con `atencion.id_documento` y migración desde la 3 que no borra datos.
- Interfaz: Vehículos avisa cuántas atenciones se restauraron y actualiza la lista; el historial abierto también se actualiza.
- Depuración: `ESTADO_RESPALDO` muestra el documento de origen de cada atención restaurada.
- Pruebas: `RestauracionRespaldoTest` (10 en la JVM) y dos instrumentadas en `MigracionesTest`. Quedan 156 pruebas, 118 en la JVM y 38 instrumentadas.
- Compilación: `versionName` pasa a 1.2.0 y `versionCode` a 4.

## 1.1.1 (22 de noviembre de 2026)

No cambia el comportamiento de la app.

- Pruebas: se agregan las de carga de la inferencia y las de estrés de la captura y del respaldo (`CargaInferenciaTest`, `EstresAdquisicionTest`, `EstresRespaldoTest`), escritas el 28 de octubre. Quedan 144 pruebas, 108 en la JVM y 36 instrumentadas.
- Documentación: se agrega este registro de cambios y la sección Versiones del README.
- Compilación: `versionName` pasa a 1.1.1 y `versionCode` a 3.

## 1.1.0 (21 de octubre de 2026)

Inicio de sesión y respaldo en la nube (RF-08 y RF-09). La captura, el diagnóstico y el historial siguen funcionando sin internet.

- Cuenta: inicio de sesión con Google por Credential Manager y Firebase Authentication. La sesión queda guardada y solo el primer ingreso necesita conexión.
- Respaldo: cada atención guardada se sube a Cloud Firestore con un trabajo de WorkManager que espera a que haya red y reintenta si falla. Solo se suben las atenciones de la cuenta con sesión.
- Seguridad: reglas de Firestore que limitan cada cuenta a `usuarios/{su uid}`. El archivo `google-services.json` queda fuera del repositorio.
- Base de datos: versión 3 del esquema, con migración desde la 2 que no borra datos.
- Interfaz: pantalla de inicio de sesión, menú de la cuenta con Cerrar sesión y marca de respaldada o pendiente en el historial.

## 1.0.0 (19 de octubre de 2026)

Primera versión entregable, depurada en el teléfono.

- Adquisición: adaptador ELM327 por Bluetooth clásico, con reconexión, y adaptador de demostración que reproduce atenciones grabadas.
- Validación: las nueve reglas del protocolo y el dictamen (completa, parcial o rechazada).
- Procesamiento: fila de 14 características, igual a la de la herramienta con que se entrena el modelo.
- Inferencia: modelo ONNX incluido en la app, con los parámetros desviados y los códigos leídos.
- Datos: base local en SQLite con Room, nueve tablas, versión 2 del esquema.
- Interfaz: pantallas Vehículos, Captura, Diagnóstico e Historial.
- Correcciones hechas al depurar en el teléfono: límite de 84 °C de la regla 4, barométrica de la regla 9, guardado de la atención sin diagnóstico, interruptor del modo demostración en modo oscuro y mensaje de error ante un dispositivo que no es ELM327.
